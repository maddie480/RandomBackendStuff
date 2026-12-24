package ovh.maddie480.randomstuff.backend.celeste.crontabs;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ovh.maddie480.randomstuff.backend.utils.ConnectionUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

import static ovh.maddie480.randomstuff.backend.celeste.crontabs.EverestPRLabelSlapper.authenticatedGitHubPost;
import static ovh.maddie480.randomstuff.backend.celeste.crontabs.EverestPRLabelSlapper.iterateThroughPullRequests;
import static ovh.maddie480.randomstuff.backend.celeste.crontabs.EverestVersionLister.authenticatedGitHubRequest;

public class ReviewsPlease {
    private static final Logger log = LoggerFactory.getLogger(ReviewsPlease.class);

    public static void main() throws IOException {
        for (String repo : Arrays.asList(
                "EverestAPI/Olympus",
                "EverestAPI/CelesteCollabUtils2",
                "maddie480/RandomStuffWebsite",
                "maddie480/RandomBackendStuff",
                "maddie480/ExtendedVariantMode",
                "maddie480/MaddieHelpingHand",
                "maddie480/JungleHelper",
                "maddie480/EverestInDocker",
                "maddie480/CelestePico8MapEditor",
                "maddie480/Vencord-MoreUserTags",
                "maddie480/SaveFilePortraits",
                "maddie480/SmallCelesteModCollection",
                "maddie480/DashCountMod",
                "maddie480/Vencord-AutoThemeSwitcher"
        )) {
            iterateThroughPullRequests(repo, pr -> begForReviews(repo, pr));
        }
    }

    private static void begForReviews(String repo, JSONObject pr) throws IOException {
        int prNumber = pr.getInt("number");
        JSONObject reviewerList = ConnectionUtils.runWithRetry(() -> {
            try (InputStream is = authenticatedGitHubRequest("https://api.github.com/repos/" + repo + "/pulls/" + prNumber + "/requested_reviewers")) {
                return new JSONObject(new JSONTokener(is));
            }
        });
        for (int i = 0; i < reviewerList.getJSONArray("users").length(); i++) {
            if (reviewerList.getJSONArray("users").getJSONObject(i).getString("login").equals("maddie480")) {
                log.debug("maddie480's review was already requested on " + repo + "#" + prNumber + ", skipping");
                return;
            }
        }

        JSONObject reviewRequest = new JSONObject();
        JSONArray userList = new JSONArray();
        reviewRequest.put("reviewers", userList);
        userList.put("maddie480");
        ConnectionUtils.runWithRetry(() -> {
            authenticatedGitHubPost("https://api.github.com/repos/" + repo + "/pulls/" + prNumber + "/requested_reviewers", reviewRequest, 201);
            return null;
        });
        log.info("maddie480's review was successfully requested on " + repo + "#" + prNumber);
    }
}
