package ovh.maddie480.randomstuff.backend.celeste.crontabs;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.json.JSONArray;
import org.json.JSONObject;
import ovh.maddie480.randomstuff.backend.SecretConstants;
import ovh.maddie480.randomstuff.backend.utils.ConnectionUtils;
import ovh.maddie480.randomstuff.backend.utils.WebhookExecutor;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

import static ovh.maddie480.randomstuff.backend.celeste.crontabs.EverestPRLabelSlapper.BOT_MANAGED_LABELS;
import static ovh.maddie480.randomstuff.backend.celeste.crontabs.EverestPRLabelSlapper.iterateThroughPullRequests;

public class EverestPRDigest {
    private record the(int number, String name, long ts) {
    }

    public static void main() throws IOException {
        if (ZonedDateTime.now().getDayOfWeek() != DayOfWeek.SUNDAY) return;

        String now = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE);
        File digestRecord = new File("last_digest.txt");
        { // check if we already sent the digest today
            String then = FileUtils.readFileToString(digestRecord, StandardCharsets.UTF_8);
            if (now.equals(then)) return;
        }

        Map<String, List<the>> prsByLabel = new TreeMap<>();

        { // fetch and sort out the PRs
            final List<Pair<String, the>> prList = new LinkedList<>();

            iterateThroughPullRequests("EverestAPI/Everest", pr -> {
                String label = pr.getJSONArray("labels").toList().stream()
                        .map(o -> (Map<String, String>) o)
                        .map(l -> l.get("name"))
                        .filter(BOT_MANAGED_LABELS::contains)
                        .findFirst().orElse(null);
                if (label == null) return;
                long updatedAt = ZonedDateTime.parse(pr.getString("updated_at"), DateTimeFormatter.ISO_OFFSET_DATE_TIME).toEpochSecond();
                prList.add(Pair.of(label, new the(pr.getInt("number"), pr.getString("title"), updatedAt)));
            });

            for (Pair<String, the> member : prList) {
                List<the> theList = prsByLabel.getOrDefault(member.getKey(), new ArrayList<>());
                theList.add(member.getValue());
                prsByLabel.put(member.getKey(), theList);
            }
            for (List<the> entry : prsByLabel.values()) {
                entry.sort((a, b) -> (int) (b.ts - a.ts));
            }
        }

        // do the discord
        JSONArray fields = new JSONArray();
        for (Map.Entry<String, List<the>> prCat : prsByLabel.entrySet()) {
            List<StringBuilder> values = new ArrayList<>();
            StringBuilder currentValue = new StringBuilder();
            values.add(currentValue);

            for (the pr : prCat.getValue()) {
                StringBuilder provisional = new StringBuilder();
                provisional.append("- [#").append(pr.number).append("]")
                        .append("(<https://github.com/EverestAPI/Everest/pull/").append(pr.number).append(">)")
                        .append(" - ").append(pr.name)
                        .append(" - <t:").append(pr.ts).append(":R>")
                        .append("\n");
                if (currentValue.length() + provisional.length() > 1024) {
                    values.add(currentValue = new StringBuilder());
                }
                currentValue.append(provisional);
            }

            boolean first = true;
            for (StringBuilder value : values) {
                String result = value.toString();
                result = result.substring(0, result.length() - 1);

                JSONObject field = new JSONObject();
                field.put("name", prCat.getKey() + (first ? "" : " (continued)"));
                field.put("value", result);
                field.put("inline", false);
                fields.put(field);

                first = false;
            }
        }

        JSONObject embed = new JSONObject();
        embed.put("title", "Everest PR Digest");
        embed.put("url", "https://github.com/EverestAPI/Everest/pulls");
        embed.put("color", 3878218);
        embed.put("fields", fields);
        embed.put("description", prsByLabel.entrySet().stream()
                .map(e -> "- **" + e.getValue().size() + "**" + (e.getValue().size() != 1 ? " PRs" : " PR") + " in status _" + e.getKey() + "_")
                .collect(Collectors.joining("\n")) + "\n\n_The timestamps next to each PR are last updated dates._");

        ConnectionUtils.runWithRetry(() -> {
            WebhookExecutor.executeWebhook(
                    SecretConstants.EVEREST_PR_DIGEST_DUMPING_GROUND,
                    "https://avatars.githubusercontent.com/u/212421949?v=4",
                    "Maddie-Bot",
                    "",
                    Collections.singletonList(embed.toMap())
            );
            return null;
        });

        FileUtils.writeStringToFile(digestRecord, now, StandardCharsets.UTF_8);
    }
}
