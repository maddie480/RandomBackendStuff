package ovh.maddie480.randomstuff.backend.celeste.crontabs;

import org.apache.commons.io.IOUtils;
import org.apache.commons.io.function.IORunnable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.ModDatabase;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.ModUpdater;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.model.EverestYamlEntryRecord;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.model.FileRecord;
import ovh.maddie480.randomstuff.backend.utils.ConnectionUtils;
import ovh.maddie480.randomstuff.backend.utils.ParallelzUtilz;
import ovh.maddie480.randomstuff.backend.utils.YamlUtil;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A utility script that goes over the "remirror_please" files and checks the files again.
 * - "already good": the hashes matched, nothing to do
 * - "correctly bonked": the hashes don't match, set xxHash to null and isLeader to false
 * - "errored": mod is undownloadable, fix the mirrorName and reupload a backup to the mirror
 * then run a full update check.
 */
public class CheckFilesToRemirror {
    private static final Logger log = LoggerFactory.getLogger(CheckFilesToRemirror.class);

    static void main() throws IOException {
        List<FileRecord> filesToCheck;
        try (ModDatabase database = new ModDatabase()) {
            filesToCheck = database.listLatestVersions().stream()
                    .map(ModDatabase.ModLatestVersion::file)
                    .filter(file -> file.mirrorName.startsWith("remirror_") && file.mirrorName.endsWith("_please"))
                    .toList();
        }

        ParallelzUtilz.runInParallel(filesToCheck.stream()
                .<ParallelzUtilz.ExplodyRunnable>map(file -> (() -> {
                    try {
                        silentRunWithRetry(() -> {
                            Path tempFile = Files.createTempFile("gamebananaisafunctionalwebsite_", ".bin");
                            try {
                                checkYamlInZip(file, tempFile);
                            } finally {
                                if (Files.exists(tempFile)) Files.delete(tempFile);
                            }
                        });
                    } catch (IOException e) {
                        log.warn("{}: errored: {}", file.mainUrl, e.toString());
                    }
                }))
                .toList());
    }

    private static void checkYamlInZip(FileRecord file, Path tempFile) throws IOException {
        try (InputStream is = ConnectionUtils.openStreamWithTimeout(file.mainUrl);
             OutputStream os = Files.newOutputStream(tempFile)) {
            IOUtils.copy(is, os);
        }
        try (InputStream is = Files.newInputStream(tempFile)) {
            if (ModUpdater.computeXXHash(is).equals(file.xxHash)) {
                log.info("{}: already good", file.mainUrl);
                return;
            }
        }

        try (InputStream is = Files.newInputStream(tempFile);
             ZipInputStream zip = new ZipInputStream(is)) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (!e.getName().equals("everest.yaml") && !e.getName().equals("everest.yml")) continue;

                List<EverestYamlEntryRecord> yaml = YamlUtil.loadEverestYaml(zip);
                if (yaml.stream().noneMatch(a -> a.Name.equals(file.modId))) {
                    throw new IOException("bad yaml name");
                }
                log.warn("{}: correctly bonked", file.mainUrl);
                file.xxHash = null;
                return;
            }
            throw new IOException("yaml not found");
        }
    }

    private static void silentRunWithRetry(IORunnable a) throws IOException {
        int i = 0;
        while (true) {
            try {
                a.run();
                return;
            } catch (IOException e) {
                i++;
                if (i >= 3) throw e;
            }
        }
    }
}
