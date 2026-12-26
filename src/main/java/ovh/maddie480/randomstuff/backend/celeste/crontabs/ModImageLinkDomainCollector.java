package ovh.maddie480.randomstuff.backend.celeste.crontabs;

import org.apache.commons.lang3.tuple.Pair;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ovh.maddie480.randomstuff.backend.celeste.moddatabase.ModDatabase;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

public class ModImageLinkDomainCollector {
    private static final Logger log = LoggerFactory.getLogger(ModImageLinkDomainCollector.class);

    public static void main() throws IOException {
        try (ModDatabase database = new ModDatabase()) {
            Map<String, Set<String>> listOfImageSourcesByDomain = database.allMods.stream()
                    .map(m -> m.description)
                    .map(d -> Jsoup.parse(d).select("img").stream()
                            .map(q -> {
                                String the = q.attr("src").substring(8);
                                return Pair.of(the.substring(0, the.indexOf("/")), q.attr("src"));
                            }).toList())
                    .flatMap(List::stream)
                    .filter(s -> s.getRight().startsWith("https://"))
                    .collect(Collectors.toMap(Pair::getKey,
                            p -> Collections.singleton(p.getValue()), (a, b) -> {
                                Set<String> c = new TreeSet<>(a);
                                c.addAll(b);
                                return c;
                            }));

            log.debug("List of images by source domain:\n{}", new JSONObject(listOfImageSourcesByDomain).toString(4));

            if (!listOfImageSourcesByDomain.keySet().equals(new HashSet<>(Arrays.asList(
                    "files.catbox.moe", // OK: file host
                    "github.com", // OK: file host
                    "raw.githubusercontent.com", // OK: file host
                    "em-content.zobj.net", // OK: Emojipedia CDN
                    "cdn.discordapp.com", // OK: custom emotes
                    "everestapi.github.io", // OK: duh
                    "images.gamebanana.com", // OK: duh
                    "files.gamebanana.com", // OK: duh
                    "i.kym-cdn.com", // OK: KnowYourMeme CDN
                    "bunshine.neocities.org", // OK: personal website from community member
                    "i.ibb.co", // OK: image host
                    "puu.sh", // OK: image host
                    "i.imgur.com", // OK: image host
                    "www.gstatic.com", // OK: Google CDN
                    "i.pinimg.com", // OK: image host

                    "intro-car-tileset.johnystar.moe", // NO: dead domain
                    "img.shields.io", // NO: badges used by slop
                    "omori.wiki", // NO: dead domain
                    "resources.crowdcontrol.live", // NO: commercial project
                    "d1au4vljv71t01.cloudfront.net", // NO: what is this? only used by an NSFW mod
                    "media.discordapp.net", // NO: Discord attachments, don't work anymore
                    "maddie480.ovh" // NO: already covered by 'self' lmfao
            )))) {
                throw new IOException("The source domains for images changed, check it out!");
            }
        }
    }
}
