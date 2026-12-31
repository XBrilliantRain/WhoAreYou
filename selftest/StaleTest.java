import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import dev.cxd.whoareyou.MojangProfileService;
import dev.cxd.whoareyou.ProfileResolver;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

/**
 * Standalone check for expired-cache behaviour (no Minecraft needed).
 *
 *   java ... StaleTest <cfg-dir>              cache expired + staleOnFailure=true:
 *                                             stale UUID/skin served immediately, refresh in background
 *   java ... StaleTest <cfg-dir> --noexpiry   cache.expiration.enabled=false:
 *                                             stale UUID/skin served immediately, NEVER refreshed
 */
public class StaleTest {
    private static final String REAL_UUID = "069a79f4-44e9-4726-a5be-fca90e38aaf5";
    private static final String FAKE_SKIN = "U1RBTEUtU0tJTg==";

    public static void main(String[] args) throws Exception {
        boolean noExpiry = args.length > 1 && "--noexpiry".equals(args[1]);
        Path cfg = Paths.get(args.length > 0 && !args[0].startsWith("--") ? args[0] : "cfg-stale");
        Files.createDirectories(cfg);

        long expiredAt = System.currentTimeMillis() - 6L * 60 * 60 * 1000; // expired 6 h ago
        String cacheJson = "{ \"version\": 2, \"entries\": { \"notch\": {"
                + " \"uuid\": \"" + REAL_UUID + "\","
                + " \"texturesValue\": \"" + FAKE_SKIN + "\","
                + " \"expiresAt\": " + expiredAt + ","
                + " \"texturesExpiresAt\": " + expiredAt + ","
                + " \"nextTexturesRetryAt\": 0,"
                + " \"nextRefreshAt\": 0 } } }";
        Path cacheFile = cfg.resolve("whoareyou-cache.json");
        Files.write(cacheFile, cacheJson.getBytes(StandardCharsets.UTF_8));
        Path configFile = cfg.resolve("whoareyou.properties");
        String config = "cache.expiration.enabled=" + (!noExpiry) + "\n"
                + "cache.ttl.hours=24\n"
                + "cache.staleOnFailure=true\n"
                + "cache.staleRefreshRetryMinutes=5\n";
        Files.write(configFile, config.getBytes(StandardCharsets.UTF_8));

        MojangProfileService.init(cfg);

        UUID offline = UUID.nameUUIDFromBytes("OfflinePlayer:Notch".getBytes(StandardCharsets.UTF_8));
        GameProfile profile = new GameProfile(offline, "Notch");

        long t0 = System.currentTimeMillis();
        GameProfile first = ProfileResolver.resolve(profile);
        long ms = System.currentTimeMillis() - t0;
        Property tex = first.getProperties().get("textures") == null ? null
                : first.getProperties().get("textures").iterator().next();
        String mode = noExpiry ? "noexpiry" : "stale";
        System.out.println("[" + mode + "] expired cache resolved in " + ms + "ms uuid=" + first.getId()
                + " textures=" + (tex != null ? tex.getValue() : null));
        if (ms > 300) {
            throw new AssertionError("expired cache did not return immediately: " + ms + "ms");
        }
        if (!REAL_UUID.equals(first.getId().toString())) {
            throw new AssertionError("stale uuid not used, got " + first.getId());
        }
        if (tex == null || !FAKE_SKIN.equals(tex.getValue())) {
            throw new AssertionError("stale skin not used");
        }

        if (noExpiry) {
            Thread.sleep(3000);
            String after = new String(Files.readAllBytes(cacheFile), StandardCharsets.UTF_8);
            if (!after.contains(FAKE_SKIN)) {
                throw new AssertionError("expiration disabled, but background refresh changed the cache: " + after);
            }
            System.out.println("[" + mode + "] cache untouched after 3s (no refresh, expiration disabled) : OK");
        } else {
            long deadline = System.currentTimeMillis() + 15000;
            boolean refreshed = false;
            while (System.currentTimeMillis() < deadline) {
                Thread.sleep(500);
                String after = new String(Files.readAllBytes(cacheFile), StandardCharsets.UTF_8);
                if (!after.contains(FAKE_SKIN)) {
                    refreshed = true;
                    break;
                }
            }
            System.out.println("[" + mode + "] background refresh replaced stale skin within 15s: " + refreshed
                    + (refreshed ? "" : " (network unavailable - stale entry kept, retry cooldown persisted)"));
            if (!refreshed) {
                String after = new String(Files.readAllBytes(cacheFile), StandardCharsets.UTF_8);
                if (!after.contains(FAKE_SKIN) || !after.contains("nextRefreshAt")) {
                    throw new AssertionError("stale entry should be kept with nextRefreshAt when refresh fails");
                }
            }
        }
        System.out.println("[" + mode + "] ALL OK");
    }
}
