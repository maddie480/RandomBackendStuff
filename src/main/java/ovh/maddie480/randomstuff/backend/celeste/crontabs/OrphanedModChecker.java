package ovh.maddie480.randomstuff.backend.celeste.crontabs;

import org.apache.commons.lang3.tuple.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ovh.maddie480.randomstuff.backend.SecretConstants;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.ModDatabase;
import ovh.maddie480.randomstuff.backend.utils.ConnectionUtils;
import ovh.maddie480.randomstuff.backend.utils.WebhookExecutor;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

public class OrphanedModChecker {
    private static final Logger log = LoggerFactory.getLogger(OrphanedModChecker.class);

    /**
     * This object allows to parse and print out version numbers like ones from C#.
     * Pulled straight from the everest.yaml validator from the frontend:
     * https://github.com/maddie480/RandomStuffWebsite/blob/main/src/main/java/ovh/maddie480/randomstuff/frontend/EverestYamlValidatorService.java
     */
    private static class Version {
        public int[] parts;
        public final String versionString;

        public Version(String versionString) {
            this.versionString = versionString;

            // Everest ignores everything after the - if present.
            if (versionString.contains("-")) {
                versionString = versionString.substring(0, versionString.indexOf("-"));
            }

            String[] split = versionString.split("\\.");

            if (split.length < 2 || split.length > 4) {
                throw new IllegalArgumentException("Cannot parse version number \"" + versionString + "\": " +
                        "there are " + split.length + " part(s) which is not between 2 and 4.");
            }

            parts = new int[4];

            for (int i = 0; i < split.length; i++) {
                try {
                    parts[i] = Integer.parseInt(split[i]);
                    if (parts[i] < 0) {
                        throw new IllegalArgumentException("Part " + (i + 1) + " of version number \"" + versionString + "\" is negative!");
                    }
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Part " + (i + 1) + " of version number \"" + versionString + "\" isn't an integer.");
                }
            }
        }

        /**
         * Checks if this version satisfies the dependency on the given version (major version matches, minor version is higher).
         * For example, 1.3.0 satisfies the dependency on 1.2.0 but not on 1.3.1 or 0.5.0.
         */
        public String satisfiesDependencyOn(Version other) {
            if (parts[0] != other.parts[0]) {
                return "Latest version in database (" + versionString + ") has different major version as version " + other.versionString +
                        " defined in your everest.yaml.";
            } else {
                for (int i = 1; i < 4; i++) {
                    if (parts[i] < other.parts[i]) {
                        return "Latest version in database (" + versionString + ") is lower than version " + other.versionString +
                                " defined in your everest.yaml.";
                    } else if (parts[i] > other.parts[i]) {
                        break;
                    }
                }
            }
            return null;
        }
    }

    private static Map<String, List<String>> listUnsatisfiedDependencies(ModDatabase database) {
        Map<String, Version> knownMods = database.listLatestVersions().stream()
                .filter(mf -> versionNumberIsValid(mf.file().modVersion))
                .collect(Collectors.toMap(mf -> mf.file().modId, mf -> new Version(mf.file().modVersion)));

        return database.listLatestVersions().stream()
                .map(mf -> Arrays.stream(mf.file().dependencies)
                        .filter(d -> !Arrays.asList("Celeste", "Everest", "EverestCore").contains(d.name))
                        .filter(d -> versionNumberIsValid(d.version))
                        .filter(d -> {
                            if (!knownMods.containsKey(d.name)) {
                                log.debug("Unsatisfied dependency for {}: {} does not exist", mf.file().modId, d.name);
                                return true;
                            }

                            String reason = knownMods.get(d.name).satisfiesDependencyOn(new Version(d.version));
                            if (reason != null) {
                                log.debug("Unsatisfied dependency for {}: {}", mf.file().modId, reason);
                                return true;
                            }
                            return false;
                        })
                        .map(d -> d.name)
                        .distinct()
                        .map(d -> Pair.of(d, new ArrayList<>(Collections.singleton(mf.file().modId))))
                        .toList()
                )
                .flatMap(List::stream)
                .collect(Collectors.toMap(Pair::getLeft, Pair::getRight, (a, b) -> {
                    a.addAll(b);
                    return a;
                }));
    }

    private static boolean versionNumberIsValid(String modVersion) {
        if (modVersion == null) return false;

        try {
            new Version(modVersion);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private final Map<String, List<String>> initialState;
    private final Path stateFile = Paths.get("previous_orphaned_mod_state.ser");

    public OrphanedModChecker() {
        log.info("Loading existing orphan mods...");
        Map<String, List<String>> existing = null;
        try (ObjectInputStream ois = new ObjectInputStream(Files.newInputStream(stateFile))) {
            existing = (Map<String, List<String>>) ois.readObject();
        } catch (IOException | ClassNotFoundException e) {
            log.error("Failed to load previous state for OrphanedModChecker", e);
        }
        initialState = existing;
    }

    public void checkForChanges(ModDatabase database) throws IOException {
        log.info("Checking for new orphan mods...");
        Map<String, List<String>> newState = listUnsatisfiedDependencies(database);

        if (initialState != null) {
            for (Map.Entry<String, List<String>> the : newState.entrySet()) {
                List<String> before = initialState.getOrDefault(the.getKey(), Collections.emptyList());
                Set<String> extraOrphans = new TreeSet<>(the.getValue());
                before.forEach(extraOrphans::remove);
                if (!extraOrphans.isEmpty()) {
                    yell(database, the.getKey(), extraOrphans);
                }
            }
        }

        try (ObjectOutputStream oos = new ObjectOutputStream(Files.newOutputStream(stateFile))) {
            oos.writeObject(newState);
        }
    }

    private static void yell(ModDatabase database, String dependencyId, Set<String> extraOrphans) {
        try {
            for (String webhook : SecretConstants.GAMEBANANA_ISSUES_ALERT_HOOKS) {
                ConnectionUtils.runWithRetry(() -> {
                    WebhookExecutor.executeWebhook(
                            webhook,
                            "https://raw.githubusercontent.com/maddie480/RandomBackendStuff/main/webhook-avatars/gamebanana.png",
                            "Banana Watch",
                            formatMessage(database, dependencyId, extraOrphans)
                    );
                    return null;
                });
            }
        } catch (IOException e) {
            log.warn("Couldn't trigger the orphaned mod checker alert, skipping", e);
        }
    }

    private static String formatMessage(ModDatabase database, String dependencyId, Set<String> extraOrphans) {
        StringBuilder message = new StringBuilder(":warning: ");
        int i = 0;
        for (String orphan : extraOrphans) {
            if (i != 0) {
                if (i == extraOrphans.size() - 1) message.append(" and ");
                else message.append(", ");
            }
            message.append(linkToMod(database, orphan));
            i++;
            if (i == 4 && extraOrphans.size() != 5) {
                message.append(" and **").append(extraOrphans.size() - i).append("** others");
                break;
            }
        }
        if (extraOrphans.size() == 1) message.append(" has a new unsatisfied dependency");
        else message.append(" have new unsatisfied dependencies");
        message.append(" on ").append(linkToMod(database, dependencyId)).append("!");
        return message.toString();
    }

    private static String linkToMod(ModDatabase database, String modId) {
        String link = database.listLatestVersions().stream()
                .filter(mf -> mf.file().modId.equals(modId))
                .findFirst()
                .map(mf -> mf.mod().pageUrl)
                .orElse(null);

        if (link == null) return "**" + modId + "**";
        return "**[" + modId + "](<" + link + ">)**";
    }
}
