package ovh.maddie480.randomstuff.backend.celeste.crontabs;

import org.apache.commons.io.IOUtils;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ovh.maddie480.randomstuff.backend.SecretConstants;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.ModDatabase;
import ovh.maddie480.randomstuff.backend.utils.ConnectionUtils;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class ModBrowserCamo {
    private static final Path baseDirectory = Paths.get("/shared/celeste/mod-browser-camo");
    private static final Logger log = LoggerFactory.getLogger(ModBrowserCamo.class);

    public static void main() throws IOException {
        Set<String> imageUrls;
        try (ModDatabase database = new ModDatabase()) {
            imageUrls = database.allMods.stream()
                    .filter(mod -> Arrays.stream(mod.contentWarnings)
                            .noneMatch(warn -> warn.severity >= 2))
                    .map(mod -> Jsoup.parse(mod.description).select("img").stream()
                            .map(img -> img.attr("src"))
                            .filter(link -> link.startsWith("http://") || link.startsWith("https://"))
                            .toList())
                    .flatMap(List::stream)
                    .collect(Collectors.toSet());
        }

        Set<String> successes = new HashSet<>();
        for (String imageUrl : imageUrls) {
            try {
                String savedAs = ConnectionUtils.runWithRetry(() -> attemptDownloading(imageUrl));
                if (savedAs != null) successes.add(savedAs);
            } catch (IOException e) {
                log.warn("Skipping {}, I/O error", imageUrl);
            }
        }

        try (Stream<Path> p = Files.list(baseDirectory)) {
            List<Path> filesToDelete = p
                    .filter(path -> !successes.contains(path.getFileName().toString()))
                    .toList();

            for (Path f : filesToDelete) {
                Files.delete(f);
                log.info("Deleted file {}", f.getFileName());
            }
        }

        check();
    }

    private static String attemptDownloading(String imageUrl) throws IOException {
        final String imageUrlOriginal = imageUrl;

        HttpURLConnection conn;
        {
            boolean auth = false;
            if (imageUrl.matches("^https://i.imgur.com/[0-9a-zA-Z.]+$")) {
                // Imgur blocks OVH, so images are downloaded elsewhere and put on Nextcloud instead
                auth = true;
                imageUrl = "https://nextcloud.maddie480.ovh/remote.php/dav/files/maddie/S3-Storage" +
                        "/Archives/Celeste/mod-browser-camo-imgur/" + imageUrl.substring(20);
            }

            log.debug("Attempting to download: {}", imageUrl);
            conn = ConnectionUtils.openConnectionWithTimeout(imageUrl);
            if (auth) {
                conn.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                        SecretConstants.NEXTCLOUD_LOGIN.getBytes(StandardCharsets.UTF_8)));
            }
        }

        String contentType = conn.getHeaderField("Content-Type");
        if (contentType == null || !contentType.matches("^image/[a-z]+$")) {
            log.warn("Skipping {} as content type is invalid: {}", imageUrl, contentType);
            return null;
        }

        long contentLength = conn.getContentLengthLong();
        String targetFileName = URLEncoder.encode(imageUrlOriginal, StandardCharsets.UTF_8) + "." + contentType.substring(contentType.indexOf("/") + 1);
        Path targetFile = baseDirectory.resolve(targetFileName);
        try (InputStream is = conn.getInputStream();
             OutputStream os = Files.newOutputStream(targetFile)) {
            IOUtils.copy(is, os);
        }

        if (contentLength >= 0 && Files.size(targetFile) != contentLength) {
            throw new IOException("Expected size was " + contentLength + ", got " + Files.size(targetFile) + " instead");
        }
        // just check that the image kinda loads at all
        ImageIO.read(targetFile.toFile());
        log.info("Successfully downloaded {} to {}", imageUrl, targetFileName);
        return targetFileName;
    }


    private static void check() throws IOException {
        final String url = "https://maddie480.ovh/img/crab_intensifies.png";
        try (InputStream original = ConnectionUtils.openStreamWithTimeout(url);
             InputStream camo = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/mod-browser-camo?" + url)) {

            int a, b;
            do {
                a = original.read();
                b = camo.read();
                if (a != b) throw new IOException("original and camo mismatch");
            } while (a != -1);
        }
    }
}
