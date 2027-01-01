package ovh.maddie480.randomstuff.backend.celeste.crontabs;

import com.google.common.collect.ImmutableMap;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.io.function.IORunnable;
import org.apache.commons.text.StringEscapeUtils;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.jsoup.nodes.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ovh.maddie480.randomstuff.backend.SecretConstants;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.ModDatabase;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.ModUpdater;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.UpdateCheckerTracker;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.model.FileRecord;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.model.ModRecord;
import ovh.maddie480.randomstuff.backend.utils.*;

import java.io.*;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * A bunch of Celeste health check routines.
 * Those are run periodically, and if one throws an exception, an alert is sent to Maddie.
 */
public class CelesteStuffHealthCheck {
    private static final Logger log = LoggerFactory.getLogger(CelesteStuffHealthCheck.class);

    /**
     * Checks that every Everest branch has a version and that we can download it.
     * Also sends out a notification to SRC staff if a new stable Everest hits.
     * Ran hourly with daily = false, and daily with daily = true.
     */

    public static void checkEverestExists(boolean daily) throws IOException {
        int latestStable = -1;
        int latestBeta = -1;
        int latestDev = -1;
        int latestDev15 = -1;

        try (InputStream is = Files.newInputStream(Paths.get("/shared/celeste/everest-versions.json"))) {
            JSONArray versionList = new JSONArray(new JSONTokener(is));

            for (Object version : versionList) {
                JSONObject versionObj = (JSONObject) version;

                switch (versionObj.getString("branch")) {
                    case "dev" -> latestDev = Math.max(latestDev, versionObj.getInt("version"));
                    case "dev-1.5" -> latestDev15 = Math.max(latestDev15, versionObj.getInt("version"));
                    case "beta" -> latestBeta = Math.max(latestBeta, versionObj.getInt("version"));
                    case "stable" -> latestStable = Math.max(latestStable, versionObj.getInt("version"));
                }
            }
        }

        if (latestStable == -1) {
            throw new IOException("There is no Everest stable version :a:");
        }
        log.debug("Latest Everest stable version: {}", latestStable);
        if (latestBeta == -1) {
            throw new IOException("There is no beta Everest version :a:");
        }
        log.debug("Latest Everest beta version: {}", latestBeta);
        if (latestDev == -1) {
            throw new IOException("There is no Everest dev version :a:");
        }
        log.debug("Latest Everest dev version: {}", latestDev);
        if (latestDev15 == -1) {
            throw new IOException("There is no Everest dev-1.5 version :a:");
        }
        log.debug("Latest Everest dev-1.5 version: {}", latestDev15);

        // check the last version we sent an SRC notification for.
        int savedLatestEverest = Integer.parseInt(FileUtils.readFileToString(new File("latest_everest.txt"), UTF_8));

        if (savedLatestEverest < latestStable) {
            // a new stable version of Everest hit! send a notification to SRC staff.
            WebhookExecutor.executeWebhook(SecretConstants.SRC_UPDATE_CHECKER_HOOK,
                    "https://raw.githubusercontent.com/maddie480/RandomBackendStuff/main/webhook-avatars/update-checker.png",
                    "Everest Update Checker",
                    "**A new Everest stable was just released!**\nThe latest stable version is now **" + latestStable + "**.");
            WebhookExecutor.executeWebhook(SecretConstants.UPDATE_CHECKER_LOGS_HOOK,
                    "https://raw.githubusercontent.com/maddie480/RandomBackendStuff/main/webhook-avatars/update-checker.png",
                    "Everest Update Checker",
                    ":information_source: Message sent to SRC staff:\n> **A new Everest stable was just released!**\n> The latest stable version is now **" + latestStable + "**.");

            // and save the fact that we notified about this version.
            FileUtils.writeStringToFile(new File("latest_everest.txt"), Integer.toString(latestStable), UTF_8);
        }

        // save the latest versions to Cloud Storage for the everest.yaml validator to use
        Files.writeString(Paths.get("/shared/celeste/latest-everest-versions.json"), new JSONObject(ImmutableMap.of(
                "stable", latestStable,
                "beta", latestBeta,
                "dev", latestDev,
                "dev-1.5", latestDev15
        )).toString());

        if (daily) {
            checkEverestVersionExists(latestStable);
            checkEverestVersionExists(latestBeta);
            checkEverestVersionExists(latestDev);
            checkEverestVersionExists(latestDev15);
        }
    }

    /**
     * Checks that every Olympus branch has a version and that we can download it for all 3 supported operating systems.
     */
    public static void checkOlympusExists(boolean daily) throws IOException {
        String latestStable = "";
        String latestMain = "";
        String latestWindowsInit = "";

        try (InputStream is = Files.newInputStream(Paths.get("/shared/celeste/olympus-versions.json"))) {
            JSONArray versionList = new JSONArray(new JSONTokener(is));

            for (Object version : versionList) {
                JSONObject versionObj = (JSONObject) version;

                switch (versionObj.getString("branch")) {
                    case "windows-init" ->
                            latestWindowsInit = maxString(latestWindowsInit, versionObj.getString("version"));
                    case "main" -> latestMain = maxString(latestMain, versionObj.getString("version"));
                    case "stable" -> latestStable = maxString(latestStable, versionObj.getString("version"));
                }
            }
        }

        if (latestStable.isEmpty()) {
            throw new IOException("There is no Olympus stable version :a:");
        }
        log.debug("Latest Olympus stable version: {}", latestStable);
        if (latestMain.isEmpty()) {
            throw new IOException("There is no Olympus dev version :a:");
        }
        log.debug("Latest Olympus dev version: {}", latestMain);
        if (latestWindowsInit.isEmpty()) {
            throw new IOException("There is no Olympus windows-init version :a:");
        }
        log.debug("Latest Olympus windows-init version: {}", latestWindowsInit);

        if (daily) {
            checkOlympusVersionExists("main");
            checkOlympusVersionExists("stable");
            checkOlympusVersionExists("windows-init");
        }
    }

    private static String maxString(String a, String b) {
        return a.compareTo(b) > 0 ? a : b;
    }

    /**
     * Checks that all artifacts of an Everest version are downloadable.
     */
    private static void checkEverestVersionExists(int versionNumber) throws IOException {
        try (InputStream is = Files.newInputStream(Paths.get("/shared/celeste/everest-versions.json"))) {
            JSONArray versionList = new JSONArray(new JSONTokener(is));

            for (Object version : versionList) {
                JSONObject versionObj = (JSONObject) version;

                if (versionObj.getInt("version") == versionNumber) {
                    String namePrefix = "everest-" + versionNumber + "-";
                    checkExists(versionObj.getString("mainDownload"), namePrefix + "main.zip");
                    checkExists(versionObj.getString("olympusMetaDownload"), namePrefix + "olympus-meta.zip");
                    checkExists(versionObj.getString("olympusBuildDownload"), namePrefix + "olympus-build.zip");
                }
            }
        }
    }

    /**
     * Checks that an Olympus version is downloadable.
     */
    private static void checkOlympusVersionExists(String branch) throws IOException {
        try (InputStream is = Files.newInputStream(Paths.get("/shared/celeste/olympus-versions.json"))) {
            JSONArray versionList = new JSONArray(new JSONTokener(is));

            for (Object version : versionList) {
                JSONObject versionObj = (JSONObject) version;

                if (branch.equals(versionObj.getString("branch"))) {
                    String namePrefix = "olympus-" + versionObj.getString("version") + "-";

                    // launcher-winforms - Windows-only artifact
                    checkExists(versionObj.getString("windowsDownload").replace("windows.main", "launcher-winforms"), namePrefix + "windows-launcher.zip");

                    // update to Lua part, common between OSes
                    checkExists(versionObj.getString("windowsDownload").replace("windows.main", "update"), namePrefix + "common-update.zip");

                    // Platform-specific artifacts (complete install + updates to C# part)
                    for (String os : Arrays.asList("windows", "macos", "linux")) {
                        checkExists(versionObj.getString(os + "Download"), namePrefix + os + "-install.zip");
                        checkExists(versionObj.getString(os + "Download").replace("main", "update"), namePrefix + os + "-update.zip");
                        if (branch.equals("windows-init"))
                            break; // macos and linux artifacts do exist, but aren't really relevant
                    }

                    break;
                }
            }
        }
    }

    public static void checkLoennVersionsListAPI() throws IOException {
        JSONObject latestVersion;
        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/loenn-versions")) {
            latestVersion = new JSONObject(new JSONTokener(is));
        }

        String prefix = "loenn-" + latestVersion.getString("tag_name");

        suffixLoop:
        for (String suffix : Arrays.asList("-windows.zip", "-linux.zip", "-macos.app.zip")) {
            for (Object o : latestVersion.getJSONArray("assets")) {
                String downloadUrl = ((JSONObject) o).getString("browser_download_url");
                if (downloadUrl.endsWith(suffix)) {
                    checkExists(downloadUrl, prefix + suffix);
                    continue suffixLoop;
                }
            }

            throw new IOException("Could not find release ending with " + prefix);
        }
    }

    /**
     * Checks that a link is downloadable, and... downloads it.
     */
    private static void checkExists(String link, String fileName) throws IOException {
        log.debug("Trying to download {} to {}...", link, fileName);

        Path target = Paths.get("/tmp/everest-versions", fileName);
        Files.createDirectories(target.getParent());

        try (InputStream is = ConnectionUtils.openStreamWithTimeout(link);
             OutputStream os = Files.newOutputStream(target)) {

            IOUtils.copy(is, os);
        }

        long size = Files.size(target);

        int minSize = 500_000;
        if (link.contains("meta")) {
            minSize = 100;
        }

        log.debug("Total size: {}, expecting at least {}", size, minSize);
        if (size < minSize) {
            throw new IOException(link + " is too small (" + size + "), that's suspicious");
        }
    }

    /**
     * Checks that the custom entity catalog was updated just now.
     * Ran daily, just after {@link CustomEntityCatalogGenerator}.
     */
    public static void checkCustomEntityCatalog() throws IOException {
        // the catalog should have just be refreshed, and the date is UTC on the frontend
        String expectedRefreshDate = ZonedDateTime.now().withZoneSameInstant(ZoneId.of("UTC"))
                .format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH));

        log.debug("Loading custom entity catalog... (expecting date: {})", expectedRefreshDate);
        if (!ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/custom-entity-catalog", UTF_8)
                .contains(expectedRefreshDate)) {

            throw new IOException("The latest refresh date of the Custom Entity Catalog is not \"" + expectedRefreshDate + "\" :a:");
        }

        expectedRefreshDate = ZonedDateTime.now().withZoneSameInstant(ZoneId.of("Europe/Paris"))
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ENGLISH));

        log.debug("Loading custom entity catalog JSON... (expecting date: {})", expectedRefreshDate);
        if (!ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/custom-entity-catalog.json", UTF_8)
                .contains(expectedRefreshDate)) {

            throw new IOException("The latest refresh date of the Custom Entity Catalog JSON is not \"" + expectedRefreshDate + "\" :a:");
        }

        log.debug("Loading custom entity dictionary...");
        if (!ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/custom-entity-dictionary.csv", UTF_8)
                .contains("\nFrostHelper/IceSpinner;Custom Spinner / Custom Spinner (Rainbow Spinner Texture)\n")) {

            throw new IOException("The custom entity dictionary doesn't contain the example entry displayed on the website!");
        }
    }

    /**
     * Checks that the list of files on Banana Mirror is the exact same as the files listed in everest_update.yaml
     * and mod_search_database.yaml (so there is no "desync" between both, and all files referenced actually exist).
     * Ran daily.
     */
    public static void checkBananaMirrorDatabaseMatch() throws IOException {
        List<String> modDownloadsRef;
        List<String> mirroredScreenshotsRef;
        List<String> richPresenceIconsRef;

        try (ModDatabase database = new ModDatabase()) {
            modDownloadsRef = database.listLatestVersions().stream()
                    .map(mf -> mf.file().mirrorName)
                    .sorted()
                    .toList();

            mirroredScreenshotsRef = database.allMods.stream()
                    .map(m -> Arrays.stream(m.screenshots)
                            .map(s -> s.mirrorName)
                            .filter(Objects::nonNull)
                            .toList())
                    .flatMap(List::stream)
                    .sorted()
                    .distinct()
                    .toList();

            richPresenceIconsRef = database.allMods.stream()
                    .map(m -> Arrays.stream(m.files)
                            .map(f -> Arrays.stream(f.richPresenceIcons)
                                    .map(r -> r.xxHash)
                                    .toList())
                            .flatMap(List::stream)
                            .toList())
                    .flatMap(List::stream)
                    .sorted()
                    .distinct()
                    .toList();
        }

        for (String mirror : Arrays.asList("https://celestemodupdater.0x0a.de",
                "https://celestemodupdater-storage.0x0a.de", "https://celestemodupdater-mirror.papyrus.0x0a.de")) {

            log.debug("Checking Banana Mirror contents ({})...", mirror);

            { // === zips referenced in everest_update.yaml should be present at https://celestemodupdater.0x0a.de/banana-mirror/
                List<String> everestUpdate = modDownloadsRef.stream()
                        .map(item -> mirror + "/banana-mirror/" + item + ".zip")
                        .toList();

                List<String> bananaMirror = ConnectionUtils.jsoupGetWithRetry(mirror + "/banana-mirror/", 4 * 1024 * 1024)
                        .select("td.indexcolname a")
                        .stream()
                        .map(a -> mirror + "/banana-mirror/" + a.attr("href"))
                        .filter(item -> !item.equals(mirror + "/banana-mirror//"))
                        .sorted()
                        .toList();

                if (!bananaMirror.equals(everestUpdate)) {
                    throw new IOException("Banana Mirror contents at " + mirror + " don't match the mod updater database");
                }

                if ("https://celestemodupdater.0x0a.de".equals(mirror)) {
                    bananaMirror = fetchFileListFromOtobotMirror("mods", "https://celestemodupdater.0x0a.de/banana-mirror/");
                    if (!bananaMirror.equals(everestUpdate)) {
                        throw new IOException("Otobot Mirror contents don't match the mod updater database");
                    }
                }
            }

            { // === images referenced in mod_search_database.yaml should be present at https://celestemodupdater.0x0a.de/banana-mirror-images/
                List<String> modSearchDatabase = mirroredScreenshotsRef.stream()
                        .map(i -> mirror + "/banana-mirror-images/" + i + ".png")
                        .toList();

                List<String> bananaMirrorImages = ConnectionUtils.jsoupGetWithRetry(mirror + "/banana-mirror-images/", 8 * 1024 * 1024)
                        .select("td.indexcolname a")
                        .stream()
                        .map(a -> mirror + "/banana-mirror-images/" + a.attr("href"))
                        .filter(item -> !item.equals(mirror + "/banana-mirror-images//"))
                        .sorted()
                        .toList();

                if (!bananaMirrorImages.equals(modSearchDatabase)) {
                    throw new IOException("Banana Mirror Images contents at " + mirror + " don't match the mod updater database");
                }

                if ("https://celestemodupdater.0x0a.de".equals(mirror)) {
                    bananaMirrorImages = fetchFileListFromOtobotMirror("screenshots", "https://celestemodupdater.0x0a.de/banana-mirror-images/");
                    if (!bananaMirrorImages.equals(modSearchDatabase)) {
                        throw new IOException("Otobot Mirror Images contents don't match the mod updater database");
                    }
                }
            }

            // these mirrors don't have Rich Presence icons
            if (Arrays.asList("https://celestemodupdater-conductor.0x0a.de",
                    "https://celestemodupdater-mirror.papyrus.0x0a.de").contains(mirror)) {
                continue;
            }

            { // === Rich Presence icons we saved locally should be present at https://celestemodupdater.0x0a.de/rich-presence-icons/
                List<String> richPresenceIconsLocal = richPresenceIconsRef.stream()
                        .map(a -> mirror + "/rich-presence-icons/" + a + ".png")
                        .toList();

                List<String> richPresenceIcons = ConnectionUtils.jsoupGetWithRetry(mirror + "/rich-presence-icons/", 4 * 1024 * 1024)
                        .select("td.indexcolname a")
                        .stream()
                        .map(a -> mirror + "/rich-presence-icons/" + a.attr("href"))
                        .filter(item -> !item.equals(mirror + "/rich-presence-icons//") && !item.equals(mirror + "/rich-presence-icons/list.json"))
                        .sorted()
                        .toList();

                // and they should also match the list present at list.json
                JSONArray richPresenceIconListJson;
                try (InputStream is = ConnectionUtils.openStreamWithTimeout(mirror + "/rich-presence-icons/list.json")) {
                    richPresenceIconListJson = new JSONArray(new JSONTokener(is));
                }
                List<String> richPresenceIconsList = new ArrayList<>();
                for (Object o : richPresenceIconListJson) {
                    richPresenceIconsList.add(mirror + "/rich-presence-icons/" + o + ".png");
                }
                richPresenceIconsList.sort(Comparator.naturalOrder());

                if (!richPresenceIcons.equals(richPresenceIconsLocal) || !richPresenceIcons.equals(richPresenceIconsList)) {
                    throw new IOException("Banana Mirror Rich Presence Icons contents at " + mirror + " don't match the ones we have saved locally");
                }

                if ("https://celestemodupdater.0x0a.de".equals(mirror)) {
                    richPresenceIcons = fetchFileListFromOtobotMirror("richPresenceIcons", "https://celestemodupdater.0x0a.de/rich-presence-icons/");
                    if (!richPresenceIcons.equals(richPresenceIconsLocal)) {
                        throw new IOException("Otobot Mirror Rich Presence Icons contents don't match the mod updater database");
                    }
                }
            }
        }
    }

    public static void checkEverestGitHubAPIMirrorMatch() throws IOException {
        for (String s : Arrays.asList(
                "everest_update.yaml",
                "mod_search_database.yaml",
                "mod_dependency_graph.yaml",
                "gamebanana-categories",
                "gamebanana-subcategories"
        )) {
            String source1 = "https://maddie480.ovh/celeste/" + s;
            String source2 = "https://everestapi.github.io/updatermirror/" + s.replace("-", "_");
            if (!source2.endsWith(".yaml")) source2 += ".yaml";

            try (InputStream is1 = ConnectionUtils.openStreamWithTimeout(source1);
                 InputStream is2 = ConnectionUtils.openStreamWithTimeout(source2)) {

                log.debug("Comparing {} files...", s);

                int i1 = 0, i2;
                while (i1 != -1) {
                    i1 = is1.read();
                    i2 = is2.read();
                    if (i1 != i2)
                        throw new IOException(s + " files don't match on maddie480.ovh and everestapi.github.io!");
                }
            }
        }

        List<String> jsonsToCheck = Arrays.asList(
                "gamebanana-featured",
                "everest-versions",
                "olympus-versions",
                "loenn-versions",
                "mod_ids_to_names.json",
                "mod_ids_to_categories.json",
                "mod_ids_to_descriptions.json"
        );
        List<Function<JSONTokener, Object>> getJavaObject = Arrays.asList(
                t -> new JSONArray(t).toList(),
                t -> new JSONArray(t).toList(),
                t -> new JSONArray(t).toList(),
                t -> new JSONObject(t).toMap(),
                t -> new JSONObject(t).toMap(),
                t -> new JSONObject(t).toMap(),
                t -> new JSONObject(t).toMap()
        );
        for (int i = 0; i < jsonsToCheck.size(); i++) {
            String s = jsonsToCheck.get(i);
            String source1 = "https://maddie480.ovh/celeste/" + s;
            String source2 = "https://everestapi.github.io/updatermirror/" + s.replace("-", "_");
            if (!source2.endsWith(".json")) source2 += ".json";

            log.debug("Comparing {} files...", s);

            Function<JSONTokener, Object> getter = getJavaObject.get(i);

            Object object1, object2;
            try (InputStream is = ConnectionUtils.openStreamWithTimeout(source1)) {
                object1 = getter.apply(new JSONTokener(is));
            }
            try (InputStream is = ConnectionUtils.openStreamWithTimeout(source2)) {
                object2 = getter.apply(new JSONTokener(is));
            }
            if (!object1.equals(object2))
                throw new IOException(s + " files don't match on maddie480.ovh and everestapi.github.io!");
        }
    }

    private static List<String> fetchFileListFromOtobotMirror(String category, String prefix) throws IOException {
        List<String> bananaMirror = new ArrayList<>();
        JSONArray modList = new JSONArray(OtobotMirror.getWithSSE("https://celestemods.com/api/gamebanana-mirror/mirror-contents/" + category));
        for (Object o : modList) {
            bananaMirror.add(prefix + o);
        }
        bananaMirror.sort(Comparator.naturalOrder());
        return bananaMirror;
    }

    /**
     * Checks that GameBanana categories didn't change overnight (because that requires changes in the updater).
     * YES means the category accepts files, NO means it doesn't.
     * Run daily.
     */
    public static void checkGameBananaCategories() throws IOException {
        Process gamebananaChecker = OutputStreamLogger.redirectErrorOutput(log,
                new ProcessBuilder("/bin/bash", "-c", "/app/static/check-gb.sh").start());

        String result = IOUtils.toString(gamebananaChecker.getInputStream(), StandardCharsets.UTF_8);
        if (!result.equals("""
                App - NO
                Article - NO
                Blog - NO
                Club - NO
                Concept - NO
                Contest - NO
                Event - NO
                Idea - NO
                Jam - NO
                Mod - YES
                Model - YES
                News - NO
                Poll - NO
                Project - NO
                Question - NO
                Request - NO
                Review - NO
                Script - NO
                Sound - YES
                Spray - YES
                Studio - NO
                Thread - NO
                Tool - YES
                Tutorial - NO
                Ware - NO
                Wiki - NO
                Wip - YES
                """)) {

            log.warn("GB categories changed!");
            throw new IOException("GB categories changed! (or the script failed...)");
        } else {
            log.debug("GB categories didn't change");
        }
        log.debug("GB categories are:\n{}", result);
    }

    /**
     * Checks that APIs for Olympus (like search and sorted list) work.
     * Run hourly.
     */
    public static void checkOlympusAPIs() throws IOException {
        // search
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/gamebanana-search?q=EXTENDED+VARIANT+MODE"), UTF_8)
                .contains("\"Name\":\"Extended Variant Mode\"")) {

            throw new IOException("Extended Variant Mode search test failed");
        }

        // sorted list
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/gamebanana-list?sort=downloads&category=GameBanana_Mod_6800&page=1"), UTF_8)
                .contains("\"Name\":\"The 2020 Celeste Spring Community Collab\"")) {

            throw new IOException("Sorted list API test failed");
        }

        // categories list
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/gamebanana-categories"), UTF_8)
                .contains("""
                        - itemtype: Obsolete
                          categoryid: GameBanana_Mod_6800
                          formatted: Maps
                          count:\s""")) {

            throw new IOException("Categories list API failed");
        }

        // subcategories list
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/gamebanana-subcategories"), UTF_8)
                .contains("""
                          - id: GameBanana_Mod_6803
                            name: Collab/Contest
                            count: \
                        """)) {

            throw new IOException("Subcategories list API failed");
        }

        // featured mods list
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/gamebanana-featured"), UTF_8)
                .contains("\"Name\":\"The 2020 Celeste Spring Community Collab\"")) {

            throw new IOException("Featured mods list API failed");
        }

        // check that the mirror is alive by downloading a GhostNet screenshot
        if (!DigestUtils.sha256Hex(ConnectionUtils.toByteArrayWithTimeout("https://celestemodupdater.0x0a.de/banana-mirror-images/img_ss_mods_5b05ac2b4b6da.png"))
                .equals("32887093611c0338d020b23496d33bdc10838185ab2bd31fa0b903da5b9ab7e7")) {

            throw new IOException("Download from mirror test failed");
        }

        // Everest versions: check that latest dev is listed
        int latestDev;
        try (BufferedReader br = Files.newBufferedReader(Paths.get("/shared/celeste/latest-everest-versions.json"))) {
            latestDev = new JSONObject(new JSONTokener(br)).getInt("dev");
        }
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/everest-versions"), UTF_8)
                .contains("\"version\":" + latestDev)) {

            throw new IOException("Everest versions test failed");
        }

        // Everest versions: check that we are getting redirected to latest dev
        HttpURLConnection redirectConnection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/download-everest?branch=dev");
        redirectConnection.setInstanceFollowRedirects(false);
        if (redirectConnection.getResponseCode() != 302 || !redirectConnection.getHeaderField("Location").contains((latestDev - 700) + "")) {
            throw new IOException("Everest redirect test failed");
        }

        // Olympus versions: check that the expected file is sent out
        try (InputStream i1 = Files.newInputStream(Paths.get("/shared/celeste/olympus-versions.json"));
             InputStream i2 = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/olympus-versions")) {

            if (!IOUtils.toString(i1, UTF_8).equals(IOUtils.toString(i2, UTF_8))) {
                throw new IOException("Olympus versions test failed");
            }
        }

        // Olympus redirect: check that we are redirected to latest stable
        String latestStableLink = null;
        try (InputStream is = Files.newInputStream(Paths.get("/shared/celeste/olympus-versions.json"))) {
            JSONArray versionList = new JSONArray(new JSONTokener(is));

            for (Object version : versionList) {
                JSONObject versionObj = (JSONObject) version;
                if ("stable".equals(versionObj.getString("branch"))) {
                    latestStableLink = versionObj.getString("windowsDownload");
                    break;
                }
            }
        }

        redirectConnection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/download-olympus?branch=stable&platform=windows");
        redirectConnection.setInstanceFollowRedirects(false);
        if (redirectConnection.getResponseCode() != 302 || !redirectConnection.getHeaderField("Location").equals(latestStableLink)) {
            throw new IOException("Olympus redirect test failed");
        }

        // Helper list
        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/helper-list")) {
            if (!IOUtils.toString(is, UTF_8).contains("\"MaxHelpingHand\"")) {
                throw new IOException("Helper list API health check failed");
            }
        }
    }

    /**
     * Checks other GameBanana-related APIs that are less critical, like deprecated versions.
     * Run daily.
     */
    public static void checkSmallerGameBananaAPIs() throws IOException {
        // "random Celeste map" button
        HttpURLConnection connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/random-map");
        connection.setInstanceFollowRedirects(true);
        connection.connect();
        if (!IOUtils.toString(ConnectionUtils.connectionToInputStream(connection), UTF_8).contains("Celeste")) {
            throw new IOException("Didn't get redirected to a random Celeste map!");
        }
        connection.disconnect();

        // GameBanana info API (used by file searcher only)
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/gamebanana-info?id=GameBanana/Mod/53650"), UTF_8)
                .contains("\"Name\":\"Extended Variant Mode\"")) {

            throw new IOException("Extended Variant Mode info check failed");
        }

        // deprecated GameBanana categories API
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/gamebanana-categories"), UTF_8)
                .contains("""
                        - itemtype: Obsolete
                          categoryid: GameBanana_Tool_Root
                          formatted: Tools
                          count:\s""")) {

            throw new IOException("Categories list API v1 failed");
        }

        // mod search database API
        final String modSearchDatabase = ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/mod_search_database.yaml", UTF_8);
        if (!modSearchDatabase.contains("Name: The 2020 Celeste Spring Community Collab")) {
            throw new IOException("mod_search_database.yaml check failed");
        }

        // mod database API
        boolean foundInDb = false;
        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/mod_database.yaml");
             BufferedReader br = new BufferedReader(new InputStreamReader(is, UTF_8))) {
            String s;
            while ((s = br.readLine()) != null) {
                if (s.equals("  name: The 2020 Celeste Spring Community Collab")) foundInDb = true;
            }
        }
        if (!foundInDb) {
            throw new IOException("Did not find expected line in mod_database.yaml");
        }

        // mod files database zip
        Path modFilesDatabaseTemp = Paths.get("/tmp/mod_files_database.zip");
        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/mod_files_database.zip");
             OutputStream os = Files.newOutputStream(modFilesDatabaseTemp)) {

            IOUtils.copy(is, os);
        }
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(modFilesDatabaseTemp))) {
            Set<String> expectedFiles;
            try (ModDatabase database = new ModDatabase()) {
                expectedFiles = database.allMods.stream()
                        .map(m -> Arrays.stream(m.files)
                                .map(f -> m.id + "/" + f.id + ".yaml")
                                .toList())
                        .flatMap(List::stream)
                        .collect(Collectors.toSet());
            }

            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!expectedFiles.contains(entry.getName())) {
                    throw new IOException("Found unexpected file: " + entry.getName());
                }
                expectedFiles.remove(entry.getName());
            }

            if (!expectedFiles.isEmpty()) {
                throw new IOException("The following files are missing from mod files database: " + String.join(", ", expectedFiles));
            }
        }
        Files.delete(modFilesDatabaseTemp);

        // mod_dependency_graph.yaml
        final String modDependencyGraph = ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/mod_dependency_graph.yaml", UTF_8);
        if (!modDependencyGraph.contains("SpringCollab2020Audio:")
                || !modDependencyGraph.contains("URL: https://gamebanana.com/mmdl/484937")
                || !modDependencyGraph.contains("- Name: SpringCollab2020Audio")
                || !modDependencyGraph.contains("  Version: 1.0.0")) {

            throw new IOException("mod_dependency_graph.yaml check failed");
        }

        // Update Checker status, widget version
        final String updateCheckerStatus = ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/update-checker-status?widget=true", UTF_8);
        if (!updateCheckerStatus.contains("<span class=\"GreenColor\">Up</span>")) {
            throw new IOException("Update checker is not OK according to status widget!");
        }

        // GameBanana "JSON to RSS feed" API
        if (!IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/gamebanana/rss-feed?_aCategoryRowIds[]=5081&_sOrderBy=_tsDateAdded,ASC&_nPerpage=10"), UTF_8)
                .contains("<title>Outcast Outback Helper</title>")) {

            throw new IOException("RSS feed by category API failed");
        }

        // mod IDs to names API
        final String modIdToNames = ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/mod_ids_to_names.json", UTF_8);
        if (!modIdToNames.contains("\"MaxHelpingHand\":\"Maddie's Helping Hand\"")) {
            throw new IOException("mod_ids_to_names.json check failed");
        }

        // mod IDs to categories API
        final String modIdToCategories = ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/mod_ids_to_categories.json", UTF_8);
        if (!modIdToCategories.contains("\"MaxHelpingHand\":\"Helpers\"")) {
            throw new IOException("mod_ids_to_categories.json check failed");
        }

        // mod IDs to descriptions API
        final String modIdToDescriptions = ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/mod_ids_to_descriptions.json", UTF_8);
        if (!modIdToDescriptions.contains("\"MaxHelpingHand\":\"A grab bag of requests\"")) {
            throw new IOException("mod_ids_to_descriptions.json check failed");
        }
    }

    /**
     * Checks that the backend is still serving Update Checker files, and that the Update Checker is still alive.
     * If the Update Checker runs into an error, it will already be posted by {@link UpdateCheckerTracker}.
     * Run hourly.
     */
    public static void updateCheckerHealthCheck() throws IOException {
        log.debug("Checking Update Checker");

        // everest_update.yaml responds
        final String everestUpdate = ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/everest_update.yaml", UTF_8);
        if (!everestUpdate.contains("SpringCollab2020Audio:") || !everestUpdate.contains("URL: https://gamebanana.com/mmdl/484937")) {
            throw new IOException("everest_update.yaml check failed");
        }

        // it matches what we have on disk
        final String fileOnDisk = FileUtils.readFileToString(new File("/shared/celeste/updater/everest-update.yaml"), UTF_8);
        if (!fileOnDisk.equals(everestUpdate)) {
            throw new IOException("everest_update.yaml on disk and on Cloud Storage don't match!");
        }

        // and the status page says everything is fine
        final String updateCheckerStatus = ConnectionUtils.toStringWithTimeout("https://maddie480.ovh/celeste/update-checker-status", UTF_8);
        if (!updateCheckerStatus.contains("The update checker is up and running!")) {
            throw new IOException("Update checker is not OK according to status page!");
        }
    }

    /**
     * Checks that the everest.yaml validator is still up and considers the Winter Collab everest.yaml valid.
     * Run daily.
     */
    public static void everestYamlValidatorHealthCheck() throws IOException {
        // write the Winter Collab everest.yaml to a file.
        FileUtils.writeStringToFile(new File("/tmp/everest.yaml"),
                """
                        - Name: WinterCollab2021
                          Version: 1.3.4
                          DLL: "Code/bin/Debug/WinterCollabHelper.dll"
                          Dependencies:
                            - Name: Everest
                              Version: 1.2707.0
                            - Name: AdventureHelper
                              Version: 1.5.1
                            - Name: Anonhelper
                              Version: 1.0.4
                            - Name: BrokemiaHelper
                              Version: 1.2.3
                            - Name: CherryHelper
                              Version: 1.6.7
                            - Name: ColoredLights
                              Version: 1.1.1
                            - Name: CollabUtils2
                              Version: 1.3.11
                            - Name: CommunalHelper
                              Version: 1.7.0
                            - Name: ContortHelper
                              Version: 1.5.4
                            - Name: CrystallineHelper
                              Version: 1.10.0
                            - Name: DJMapHelper
                              Version: 1.8.27
                            - Name: ExtendedVariantMode
                              Version: 0.19.11
                            - Name: FactoryHelper
                              Version: 1.2.4
                            - Name: FancyTileEntities
                              Version: 1.4.0
                            - Name: FemtoHelper
                              Version: 1.1.1
                            - Name: FlaglinesAndSuch
                              Version: 1.4.6
                            - Name: FrostHelper
                              Version: 1.22.4
                            - Name: HonlyHelper
                              Version: 1.3.2
                            - Name: JackalHelper
                              Version: 1.3.5
                            - Name: LunaticHelper
                              Version: 1.1.1
                            - Name: MaxHelpingHand
                              Version: 1.13.3
                            - Name: memorialHelper
                              Version: 1.0.3
                            - Name: MoreDasheline
                              Version: 1.6.3
                            - Name: OutbackHelper
                              Version: 1.4.0
                            - Name: PandorasBox
                              Version: 1.0.29
                            - Name: Sardine7
                              Version: 1.0.0
                            - Name: ShroomHelper
                              Version: 1.0.1
                            - Name: TwigHelper
                              Version: 1.1.5
                            - Name: VivHelper
                              Version: 1.4.1
                            - Name: VortexHelper
                              Version: 1.1.0
                            - Name: WinterCollab2021Audio
                              Version: 1.3.0""", UTF_8);

        { // HTML version
            // build a request to everest.yaml validator
            HttpPostMultipart submit = new HttpPostMultipart("https://maddie480.ovh/celeste/everest-yaml-validator", "UTF-8", new HashMap<>());
            submit.addFilePart("file", new File("/tmp/everest.yaml"));
            submit.addFormField("outputFormat", "html");
            HttpURLConnection result = submit.finish();

            // read the response from everest.yaml validator and check the Winter Collab is deemed valid.
            String resultBody = IOUtils.toString(ConnectionUtils.connectionToInputStream(result), StandardCharsets.UTF_8);
            if (!resultBody.contains("Your everest.yaml file seems valid!")
                    || !resultBody.contains("WinterCollab2021Audio") || !resultBody.contains("VivHelper") || !resultBody.contains("1.4.1")) {
                throw new IOException("everest.yaml validator gave unexpected output for Winter Collab yaml file");
            }
        }

        { // JSON version
            // build a request to everest.yaml validator
            HttpPostMultipart submit = new HttpPostMultipart("https://maddie480.ovh/celeste/everest-yaml-validator", "UTF-8", new HashMap<>());
            submit.addFilePart("file", new File("/tmp/everest.yaml"));
            submit.addFormField("outputFormat", "json");
            HttpURLConnection result = submit.finish();

            // read the response from everest.yaml validator and check the Winter Collab is deemed valid.
            JSONObject resultBody;
            try (InputStream is = ConnectionUtils.connectionToInputStream(result)) {
                resultBody = new JSONObject(new JSONTokener(is));
            }

            boolean found = false;
            for (Object dependency : resultBody.getJSONArray("modInfo").getJSONObject(0).getJSONArray("Dependencies")) {
                JSONObject dep = (JSONObject) dependency;
                if (dep.getString("Name").equals("VivHelper") && dep.getString("Version").equals("1.4.1")) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                throw new IOException("everest.yaml validator gave unexpected output for Winter Collab yaml file");
            }
        }

        // delete the temp file
        new File("/tmp/everest.yaml").delete();
    }

    /**
     * Checks that the font generator works by sending it the Collab Utils 2 Japanese translation, using BMFont.
     * Run daily.
     */
    public static void checkFontGeneratorBMFont() throws IOException {
        log.debug("Downloading sample dialog file...");

        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://raw.githubusercontent.com/EverestAPI/CelesteCollabUtils2/master/Dialog/Japanese.txt");
             OutputStream os = new FileOutputStream("/tmp/Japanese.txt")) {

            IOUtils.copy(is, os);
        }

        log.debug("Sending request to font generator...");

        // build a request to font generator
        HttpPostMultipart submit = new HttpPostMultipart("https://maddie480.ovh/celeste/font-generator", "UTF-8", new HashMap<>());
        submit.addFormField("font", "japanese");
        submit.addFilePart("dialogFile", new File("/tmp/Japanese.txt"));
        HttpURLConnection result = submit.finish();

        // delete the temp file
        new File("/tmp/Japanese.txt").delete();

        if (result.getResponseCode() != 200) {
            throw new IOException("Font generator responded with HTTP code " + result.getResponseCode());
        }

        String url = result.getURL().toString();
        log.debug("Font generator task tracker URL: {}", url);

        periodicCheck(() -> {
            log.debug("Loading result page: {}", url);
            try (InputStream is = ConnectionUtils.openStreamWithTimeout(url)) {
                String response = IOUtils.toString(is, UTF_8);
                if (!response.contains("Here is the font you need to place")) {
                    throw new IOException("Font generator result page does not indicate success!");
                }
            }
        });

        // read the response as a zip file
        log.debug("Loading generated font file: {}/download/0", url);
        try (ZipInputStream zip = new ZipInputStream(ConnectionUtils.openStreamWithTimeout(url + "/download/0"))) {
            for (int i = 0; i < 2; i++) {
                ZipEntry entry = zip.getNextEntry();
                if (entry == null || (!entry.getName().equals("japanese.fnt") && !entry.getName().startsWith("japanese_generated_"))) {
                    throw new IOException("Font generator ZIP had unexpected contents!");
                }
            }

            if (zip.getNextEntry() != null) {
                throw new IOException("Font generator ZIP had unexpected contents!");
            }
        }
    }

    /**
     * Checks that the font generator works by sending it the Collab Utils 2 English text file, using BMFont.
     * Run daily.
     */
    public static void checkFontGeneratorBMFontCustom() throws IOException {
        log.debug("Downloading sample dialog file...");

        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://raw.githubusercontent.com/EverestAPI/CelesteCollabUtils2/master/Dialog/English.txt");
             OutputStream os = new FileOutputStream("/tmp/English.txt")) {

            IOUtils.copy(is, os);
        }

        log.debug("Downloading sample font...");

        log.debug("Sending request to custom font generator...");

        // build a request to font generator
        HttpPostMultipart submit = new HttpPostMultipart("https://maddie480.ovh/celeste/font-generator", "UTF-8", new HashMap<>());
        submit.addFormField("font", "custom");
        submit.addFilePart("dialogFile", new File("/tmp/English.txt"));
        submit.addFilePart("fontFile", new File("/app/static/font-healthcheck.ttf"));
        submit.addFormField("fontFileName", "celeste_stuff_health_check");
        HttpURLConnection result = submit.finish();

        // delete the temp files
        new File("/tmp/English.txt").delete();

        if (result.getResponseCode() != 200) {
            throw new IOException("Font generator responded with HTTP code " + result.getResponseCode());
        }

        String url = result.getURL().toString();
        log.debug("Font generator task tracker URL: {}", url);

        periodicCheck(() -> {
            log.debug("Loading result page: {}", url);
            try (InputStream is = ConnectionUtils.openStreamWithTimeout(url)) {
                String response = IOUtils.toString(is, UTF_8);
                if (!response.contains("Here is the font you need to place")) {
                    throw new IOException("Font generator result page does not indicate success!");
                }
            }
        });

        // read the response as a zip file
        log.debug("Loading generated font file: {}/download/0", url);
        try (ZipInputStream zip = new ZipInputStream(ConnectionUtils.openStreamWithTimeout(url + "/download/0"))) {
            for (int i = 0; i < 4; i++) {
                ZipEntry entry = zip.getNextEntry();
                if (entry == null || (!entry.getName().equals("celeste_stuff_health_check.fnt") && !entry.getName().startsWith("celeste_stuff_health_check_generated_"))) {
                    throw new IOException("Font generator ZIP had unexpected contents!");
                }
            }

            if (zip.getNextEntry() != null) {
                throw new IOException("Font generator ZIP had unexpected contents!");
            }
        }
    }

    /**
     * Checks that the mod structure verifier can scan Tornado Valley successfully.
     * Run daily.
     */
    public static void checkModStructureVerifier() throws IOException {
        log.debug("Downloading Tornado Valley...");

        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://celestemodupdater-storage.0x0a.de/banana-mirror/399127.zip");
             OutputStream os = new FileOutputStream("/tmp/tornado.zip")) {

            IOUtils.copy(is, os);
        }

        log.debug("Sending Tornado Valley to mod structure verifier...");

        // build a request to mod structure verifier
        HttpPostMultipart submit = new HttpPostMultipart("https://maddie480.ovh/celeste/mod-structure-verifier", "UTF-8", new HashMap<>());
        submit.addFilePart("zipFile", new File("/tmp/tornado.zip"));
        HttpURLConnection result = submit.finish();

        // delete the temp file
        new File("/tmp/tornado.zip").delete();

        String url;
        try (InputStream is = ConnectionUtils.connectionToInputStream(result)) {
            // the response is a URL relative to maddie480.ovh.
            url = "https://maddie480.ovh" + IOUtils.toString(is, UTF_8);
        }
        log.debug("Mod structure verifier task tracker URL: {}", url);

        periodicCheck(() -> {
            log.debug("Loading result page: {}", url);
            try (InputStream is = ConnectionUtils.openStreamWithTimeout(url)) {
                String response = IOUtils.toString(is, UTF_8);
                if (!response.contains("No issue was found with your zip!")) {
                    throw new IOException("Mod structure verifier result page does not indicate success!");
                }
            }
        });
    }

    /**
     * Checks that the map tree viewer can decode the Tornado Valley bin.
     * Run daily.
     */
    public static void checkMapTreeViewer() throws IOException {
        log.debug("Checking bin-to-json API...");

        String url;
        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/everest_update.yaml")) {
            Map<String, Map<String, Object>> mapped = YamlUtil.load(is);
            url = (String) mapped.get("Monika's D-Sides").get("URL");
        }

        Path mapToJson = Paths.get("/tmp/map.json");

        {
            byte[] mapBinInput = ConnectionUtils.runWithRetry(() -> {
                try (ZipInputStream zis = new ZipInputStream(ConnectionUtils.openStreamWithTimeout(url));
                     ByteArrayOutputStream bos = new ByteArrayOutputStream()) {

                    ZipEntry entry;
                    while ((entry = zis.getNextEntry()) != null) {
                        if ("Maps/monikadsidespack/0/10-Farewell.bin".equals(entry.getName())) {
                            log.debug("Found map bin, sending...");
                            IOUtils.copy(zis, bos);
                            return bos.toByteArray();
                        }
                    }

                    throw new IOException("The map bin to use as a test was not found!");
                }
            });

            try (ByteArrayInputStream mapBin = new ByteArrayInputStream(mapBinInput)) {
                binToJsonToBin("bin-to-json", mapBin, mapToJson);
            }

            try {
                // the _package attribute is dropped, but it isn't a big deal
                OutputStreamLogger.redirectAllOutput(log,
                        new ProcessBuilder("sed", "-i", "s/\"_package\":\"NameguysGoodbye\",//",
                                mapToJson.toAbsolutePath().toString()).start()).waitFor();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }

        convertBackAndForthAndCompare(mapToJson);

        Process p = OutputStreamLogger.redirectAllOutput(log,
                new ProcessBuilder("grep", "-q", "\"texture\":\"bgs/nameguysdsides_stylegrounds/celeste_2_oldsite_bgsky_noheart\"",
                        mapToJson.toAbsolutePath().toString()).start());

        try {
            p.waitFor();
        } catch (InterruptedException e) {
            throw new IOException(e);
        }

        if (p.exitValue() != 0) {
            throw new IOException("JSON didn't contain the expected string!");
        }

        Files.delete(mapToJson);
    }

    public static void checkMapTreeViewerWithWackyEncoding() throws IOException {
        Path mapToJson = Paths.get("/tmp/map.json");

        try (InputStream is = CelesteStuffHealthCheck.class.getResourceAsStream("/two-byte-tileset-test-map.bin")) {
            binToJsonToBin("bin-to-json", is, mapToJson);
        }
        try {
            // the _package attribute is dropped, but it isn't a big deal
            OutputStreamLogger.redirectAllOutput(log,
                    new ProcessBuilder("sed", "-i", "s/\"_package\":\"\",//",
                            mapToJson.toAbsolutePath().toString()).start()).waitFor();
        } catch (InterruptedException e) {
            throw new IOException(e);
        }

        convertBackAndForthAndCompare(mapToJson);
        Files.delete(mapToJson);
    }

    private static void convertBackAndForthAndCompare(Path sourceJson) throws IOException {
        Path bin = Paths.get("/tmp/map.bin");
        Path targetJson = Paths.get("/tmp/map2.json");

        try (InputStream is = Files.newInputStream(sourceJson)) {
            binToJsonToBin("json-to-bin", is, bin);
        }
        try (InputStream is = Files.newInputStream(bin)) {
            binToJsonToBin("bin-to-json", is, targetJson);
        }

        String a, b;
        try (InputStream is = Files.newInputStream(sourceJson)) {
            a = DigestUtils.sha512Hex(is);
        }
        try (InputStream is = Files.newInputStream(targetJson)) {
            b = DigestUtils.sha512Hex(is);
        }

        if (!a.equals(b)) {
            throw new IOException("Back-and-forth bin-to-json conversions modified the map!");
        }

        Files.delete(bin);
        Files.delete(targetJson);
    }

    private static void binToJsonToBin(String url, InputStream input, Path output) throws IOException {
        HttpURLConnection connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/" + url);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setReadTimeout(300000);

        try (OutputStream os = connection.getOutputStream()) {
            log.debug("Transferred {} bytes", IOUtils.copy(input, os));
        }

        try (InputStream is = ConnectionUtils.connectionToInputStream(connection);
             OutputStream os = Files.newOutputStream(output)) {

            IOUtils.copy(is, os);
        }
    }

    /**
     * Checks that the file searcher can find Tornado Valley.
     * Run daily.
     */
    public static void checkFileSearcher() throws IOException {
        log.debug("Checking File Searcher...");

        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/file-search?" +
                "query=Graphics/Atlases/Checkpoints/Meowsmith/1/TornadoValleyConcept/A/2b_hub.png&exact=true")) {

            String result = IOUtils.toString(is, UTF_8);
            log.debug("Response to request: {}", result);

            if (!result.contains("{\"modid\":\"GameBanana/Mod/150597\",\"fileid\":\"GameBanana/399127\"}")) {
                throw new IOException("File Searcher did not return expected result!");
            }
        }
    }

    /**
     * Checks that the direct link service still works as it should, by using it with Helping Hand.
     * Also checks that the bundle download service works by downloading The Secret of Celeste Mountain (by Xaphan).
     * Run daily.
     */
    public static void checkDirectLinkService() throws IOException {
        String socmHash, xaphanHelperHash, mainUrl, mirrorName;

        try (ModDatabase database = new ModDatabase()) {
            List<ModDatabase.ModLatestVersion> mods = database.listLatestVersions();

            socmHash = mods.stream()
                    .filter(mf -> mf.file().modId.equals("TheSecretOfCelesteMountain"))
                    .findFirst()
                    .map(mf -> mf.file().xxHash)
                    .orElseThrow();

            xaphanHelperHash = mods.stream()
                    .filter(mf -> mf.file().modId.equals("XaphanHelper"))
                    .findFirst()
                    .map(mf -> mf.file().xxHash)
                    .orElseThrow();

            ModDatabase.ModLatestVersion helpingHand = mods.stream()
                    .filter(mf -> mf.file().modId.equals("MaxHelpingHand"))
                    .findFirst().orElseThrow();
            mainUrl = helpingHand.file().mainUrl;
            mirrorName = helpingHand.file().mirrorName;
        }

        // search for MaxHelpingHand
        HttpURLConnection connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/direct-link-service");
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        try (OutputStream os = connection.getOutputStream()) {
            IOUtils.write("modId=MaxHelpingHand&twoclick=&mirror=", os, UTF_8);
        }

        String resultHtml;
        try (InputStream is = ConnectionUtils.connectionToInputStream(connection)) {
            resultHtml = IOUtils.toString(is, UTF_8);
        }
        if (!resultHtml.contains("https://maddie480.ovh/celeste/dl?id=MaxHelpingHand&amp;twoclick=1&amp;mirror=1")) {
            throw new IOException("Direct Link Service did not send the direct link!");
        }

        connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/dl?id=MaxHelpingHand&twoclick=1");
        connection.setInstanceFollowRedirects(false);
        if (!("https://0x0a.de/twoclick?" + mainUrl.substring("https://".length())).equals(connection.getHeaderField("location"))) {
            throw new IOException("Direct Link Service did not redirect to GameBanana correctly!");
        }

        connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/dl?id=MaxHelpingHand&twoclick=1&mirror=1");
        connection.setInstanceFollowRedirects(false);
        if (!("https://0x0a.de/twoclick?celestemodupdater.0x0a.de/banana-mirror/" + mirrorName + ".zip").equals(connection.getHeaderField("location"))) {
            throw new IOException("Direct Link Service did not redirect to mirror correctly!");
        }

        connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/gb?id=MaxHelpingHand");
        connection.setInstanceFollowRedirects(false);
        if (!("https://gamebanana.com/mods/53687").equals(connection.getHeaderField("location"))) {
            throw new IOException("Direct Link Service did not redirect to GameBanana page correctly!");
        }

        connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/bundle-download?id=MaxHelpingHand");
        connection.setInstanceFollowRedirects(false);
        if (!("https://maddie480.ovh/celeste/dl?id=MaxHelpingHand").equals(connection.getHeaderField("location"))) {
            throw new IOException("Bundle Download service didn't redirect to Direct Link Service correctly!");
        }

        // search for bundle download of SoCM
        connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/direct-link-service");
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        try (OutputStream os = connection.getOutputStream()) {
            IOUtils.write("modId=TheSecretOfCelesteMountain&bundle=", os, UTF_8);
        }
        try (InputStream is = ConnectionUtils.connectionToInputStream(connection)) {
            resultHtml = IOUtils.toString(is, UTF_8);
        }
        if (!resultHtml.contains("https://maddie480.ovh/celeste/bundle-download?id=TheSecretOfCelesteMountain")) {
            throw new IOException("Direct Link Service did not send the bundle link!");
        }

        // bundle download of Secret of Celeste Mountain
        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/bundle-download?id=TheSecretOfCelesteMountain");
             OutputStream os = Files.newOutputStream(Paths.get("/tmp/socm.zip"))) {

            IOUtils.copy(is, os);
        }

        try (ZipFile f = new ZipFile("/tmp/socm.zip")) {
            List<String> files = f.stream().map(ZipEntry::getName).sorted().toList();
            if (!Arrays.asList("TheSecretOfCelesteMountain.zip", "XaphanHelper.zip").equals(files)) {
                throw new IOException("SoCM Bundle didn't contain the expected files!");
            }

            String actualSocmHash, actualXaphanHelperHash;
            try (InputStream is = f.getInputStream(f.getEntry("TheSecretOfCelesteMountain.zip"))) {
                actualSocmHash = ModUpdater.computeXXHash(is);
            }
            try (InputStream is = f.getInputStream(f.getEntry("XaphanHelper.zip"))) {
                actualXaphanHelperHash = ModUpdater.computeXXHash(is);
            }

            if (!actualSocmHash.equals(socmHash) || !actualXaphanHelperHash.equals(xaphanHelperHash)) {
                throw new IOException("SoCM Bundle files are corrupted!");
            }
        }

        FileUtils.forceDelete(new File("/tmp/socm.zip"));
    }

    /**
     * Checks that the page for speedrun.com update notification setup still displays properly.
     * Run daily.
     */
    public static void checkSrcModUpdateNotificationsPage() throws IOException {
        String contents = IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/src-mod-update-notifications?key="
                + SecretConstants.SRC_MOD_UPDATE_NOTIFICATIONS_KEY), UTF_8);
        if (!contents.contains("SpringCollab2020")
                || !contents.contains("The 2020 Celeste Spring Community Collab")
                || !contents.contains("https://gamebanana.com/mods/150813")) {

            throw new IOException("speedrun.com mod update notifications page does not render properly or does not have Spring Collab on it");
        }
    }

    /**
     * Checks that the Discord Bots page shows the Mod Structure Verifier server count.
     * Run daily.
     */
    public static void checkDiscordBotsPage() throws IOException {
        Document soup = ConnectionUtils.jsoupGetWithRetry("https://maddie480.ovh/discord-bots");

        String expected;
        try (InputStream is = Files.newInputStream(Paths.get("/shared/discord-bots/bot-server-counts.yaml"))) {
            int count = YamlUtil.<Map<String, Integer>>load(is).get("ModStructureVerifier");
            expected = count + " " + (count == 1 ? "server" : "servers");
        }

        if (!soup.select("#mod-structure-verifier .badge").text().equals(expected)) {
            throw new IOException("Discord Bots page does not display Mod Structure Verifier server count properly");
        }
    }

    /**
     * Checks that the #celeste_news_network subscription service page shows the webhook / subscriber count.
     * Run daily.
     */
    public static void checkCelesteNewsNetworkSubscriptionService() throws IOException {
        String contents = IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/news-network-subscription"), UTF_8);

        String expected;
        try (InputStream is = Files.newInputStream(Paths.get("/shared/celeste/celeste-news-network-subscribers.json"))) {
            int count = new JSONArray(new JSONTokener(is)).length();
            expected = "<b>" + count + " " + (count == 1 ? "webhook" : "webhooks");
        }

        if (!contents.contains(expected)) {
            throw new IOException("#celeste_news_network subscription service page does not show subscriber count anywhere!");
        }
    }

    /**
     * Checks that the static pages still respond (since they're not *that* static).
     * Run daily.
     */
    public static void checkStaticPages() throws IOException {
        for (String url : Arrays.asList(
                "https://maddie480.ovh/",
                "https://maddie480.ovh/robots.txt",
                "https://maddie480.ovh/discord-bots/timezone-bot/detect-timezone",
                "https://maddie480.ovh/discord-bots/timezone-bot/timezone-dropdown-help",
                "https://maddie480.ovh/discord-bots/terms-and-privacy",
                "https://maddie480.ovh/celeste/mod-structure-verifier-help?collabName=CollabName&collabMapName=CollabMapName&assets&xmls&nomap&multiplemaps&badmappath&badenglish&misplacedyaml&noyaml&yamlinvalid&multiyaml&missingassets&missingentities&missingfonts&badpngs"
        )) {
            log.debug("Checking response code of {}", url);
            HttpURLConnection connection = ConnectionUtils.openConnectionWithTimeout(url);
            if (connection.getResponseCode() != 200) {
                throw new IOException(url + " responded with " + connection.getResponseCode());
            }
        }
    }

    /**
     * Checks that the collab list still renders correctly, and shows at least the Anarchy Mapping Event.
     * Run daily.
     */
    public static void checkCollabList() throws IOException {
        log.debug("Checking collab list...");
        String contents = IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/collab-contest-list"), UTF_8);
        if (!contents.contains("Anarchy Mapping Event")) {
            throw new IOException("Collab list does not show Anarchy Mapping Event!");
        }

        String key = "";
        for (String s : new File("/shared/celeste/collab-list").list()) {
            try (BufferedReader br = Files.newBufferedReader(Paths.get("/shared/celeste/collab-list/" + s))) {
                JSONObject o = new JSONObject(new JSONTokener(br));
                if ("Anarchy Mapping Event".equals(o.getString("name"))) {
                    key = s.substring(0, s.length() - 5);
                }
            }
        }

        log.debug("Checking collab editor with key {}...", key);
        contents = IOUtils.toString(ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/collab-contest-editor?key=" + key), UTF_8);
        if (!contents.contains("Anarchy Mapping Event")) {
            throw new IOException("Collab editor does not show Anarchy Mapping Event!");
        }
    }

    /**
     * Checks that the latest Olympus news on Olympus also shows up on the website, by grabbing its title.
     * Run daily.
     */
    public static void checkOlympusNews() throws IOException {
        log.debug("Searching for an Olympus news entry to work with...");

        // list the Olympus news posts
        List<String> entries = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(ConnectionUtils.openStreamWithTimeout("https://everestapi.github.io/olympusnews/index.txt")))) {
            String s;
            while ((s = br.readLine()) != null) {
                if (s.endsWith(".md")) {
                    entries.add(s);
                }
            }
        }

        // sort them by descending order
        entries.sort(Comparator.<String>naturalOrder().reversed());

        // find one that has a title!
        String title = null;
        String slug = null;

        for (String entryName : entries) {
            String data = ConnectionUtils.toStringWithTimeout("https://everestapi.github.io/olympusnews/" + entryName, StandardCharsets.UTF_8);

            // split between data, preview and full text
            String yaml = data.split("\n---\n", 2)[0];
            Map<String, String> yamlParsed;
            try (ByteArrayInputStream is = new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8))) {
                yamlParsed = YamlUtil.load(is);
            }

            if (yamlParsed.containsKey("title")) {
                title = yamlParsed.get("title");
                slug = entryName.substring(0, entryName.length() - 3);
                break;
            }
        }

        title = StringEscapeUtils.escapeHtml4(title);

        log.debug("Checking that {} with title {} is present on the Olympus News page...", slug, title);

        String siteContent;
        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/olympus-news")) {
            siteContent = IOUtils.toString(is, UTF_8);
        }
        if (!siteContent.contains(title)) {
            throw new IOException("Olympus News was not found on the page!");
        }

        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/olympus-news.json")) {
            siteContent = IOUtils.toString(is, UTF_8);
        }
        if (!siteContent.contains(slug)) {
            throw new IOException("Olympus News was not found on the page!");
        }

        try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/olympus-news.xml")) {
            siteContent = IOUtils.toString(is, UTF_8);
        }
        if (!siteContent.contains(slug)) {
            throw new IOException("Olympus News was not found on the page!");
        }
    }

    /**
     * Checks that there are assets in the asset drive browser, and that we can download one from each category.
     * Run daily.
     */
    public static void checkAssetDriveBrowser() throws IOException {
        for (String category : Arrays.asList("decals", "stylegrounds", "bgtilesets", "fgtilesets", "hires", "misc")) {
            JSONArray list;
            try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/asset-drive/list/" + category)) {
                list = new JSONArray(new JSONTokener(is));
            }

            if (list.isEmpty()) {
                throw new IOException("The list of " + category + " is empty!");
            }

            String idToDownload = list.getJSONObject(0).getString("id");
            log.debug("There are {} {} on the website, trying to download {}", list.length(), category, idToDownload);

            try (InputStream is = ConnectionUtils.openStreamWithTimeout("https://maddie480.ovh/celeste/asset-drive/files/" + idToDownload)) {
                checkPngInputStreamForAssetBrowser(is);
            }

            // download the first 100 files
            StringBuilder idsToDownload = new StringBuilder("https://maddie480.ovh/celeste/asset-drive/multi-download?files=");
            Set<String> namesAlreadyUsed = new HashSet<>();
            for (int i = 0; i < list.length() && namesAlreadyUsed.size() < 100; i++) {
                String name = list.getJSONObject(i).getString("name");
                if (name.contains("/")) name = name.substring(name.lastIndexOf("/") + 1);
                if (namesAlreadyUsed.contains(name)) continue;
                namesAlreadyUsed.add(name);

                if (i != 0) idsToDownload.append(',');
                idsToDownload.append(list.getJSONObject(i).getString("id"));
            }

            int fileCount = namesAlreadyUsed.size();
            log.debug("Bulk download test of {} files: {} (names: {})", fileCount, idsToDownload, namesAlreadyUsed);

            try (ZipInputStream is = new ZipInputStream(ConnectionUtils.openStreamWithTimeout(idsToDownload.toString()))) {
                for (int i = 0; i < fileCount; i++) {
                    ZipEntry entry = is.getNextEntry();
                    if (entry == null) throw new IOException("Zip has less than " + fileCount + " files!");
                    log.debug("Reading file: {}", entry.getName());
                    checkPngInputStreamForAssetBrowser(is);
                    namesAlreadyUsed.remove(entry.getName());
                }
                if (is.getNextEntry() != null) throw new IOException("Zip has more than " + fileCount + " files!");
                if (!namesAlreadyUsed.isEmpty()) throw new IOException("Zip didn't contain the expected file names!");
            }
        }
    }

    private static void checkPngInputStreamForAssetBrowser(InputStream is) throws IOException {
        byte[] signature = new byte[8];
        int readBytes = IOUtils.read(is, signature);

        // assets have to be PNG files, no exceptions (they're filtered on MIME type)
        boolean isPng = readBytes == 8
                && signature[0] == -119 // 0x89
                && signature[1] == 0x50
                && signature[2] == 0x4E
                && signature[3] == 0x47
                && signature[4] == 0x0D
                && signature[5] == 0x0A
                && signature[6] == 0x1A
                && signature[7] == 0x0A;

        if (!isPng) {
            throw new IOException("Downloaded file is not a PNG file!");
        }

        log.debug("Downloaded {} bytes", IOUtils.consume(is) + 8);
    }

    public static void checkWipeConverter() throws IOException {
        HttpURLConnection connection = ConnectionUtils.openConnectionWithTimeout("https://maddie480.ovh/celeste/convert-wipe");
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);

        try (InputStream is = CelesteStuffHealthCheck.class.getResourceAsStream("/BlackFullHD.png");
             OutputStream os = connection.getOutputStream()) {

            IOUtils.copy(is, os);
        }

        JSONArray response;
        try (InputStream is = ConnectionUtils.connectionToInputStream(connection)) {
            response = new JSONArray(new JSONTokener(is));
        }

        /*
        We expect just 2 triangles covering the 1920x1080 surface.
        const tri1 = [
          [x, y],
          [x + width, y],
          [x + width, y + height],
        ];
        const tri2 = [
          [x, y],
          [x, y + height],
          [x + width, y + height],
        ];
        return [tri1, tri2];
         */

        if (!response.toList().equals(Arrays.asList(
                0, 0,
                1920, 0,
                1920, 1080,

                0, 0,
                0, 1080,
                1920, 1080
        ))) {
            throw new IOException("Wipe Converter didn't return the expected data!");
        }
    }

    private static void periodicCheck(IORunnable function) throws IOException {
        int i = 0;
        while (true) {
            i++;

            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }

            try {
                function.run();
                log.debug("Check {}/60 OK!", i);
                return;
            } catch (IOException e) {
                log.debug("Check {}/60 failed", i);
                // 60 tries = 5 minutes
                if (i == 60) throw e;
            }
        }
    }

    public static void checkHasEverestYamlConsistency() throws IOException {
        try (ModDatabase database = new ModDatabase()) {
            for (ModRecord mod : database.allMods) {
                for (FileRecord file : mod.files) {
                    boolean shouldHasEverestYaml = Arrays.stream(file.fileListing).anyMatch(
                            f -> f.equals("everest.yaml") || f.equals("everest.yml"));

                    if (shouldHasEverestYaml != file.hasEverestYaml) {
                        throw new IOException("File " + file.id + " has an incorrect hasEverestYaml property!");
                    }
                }
            }
        }
    }
}
