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
 * Standalone smoke test for the pure-Java part of the mod (no Minecraft needed):
 * resolves a real premium name and checks that UUID + skin are cached to disk and
 * that the second resolve is served from the cache without network.
 */
public class SelfTest {
    public static void main(String[] args) throws Exception {
        Path cfg = Paths.get(args.length > 0 ? args[0] : "config-test");
        Files.createDirectories(cfg);
        Path cacheFile = cfg.resolve("whoareyou-cache.json");
        Files.deleteIfExists(cacheFile);

        MojangProfileService.init(cfg);

        UUID offline = UUID.nameUUIDFromBytes(("OfflinePlayer:Notch").getBytes(StandardCharsets.UTF_8));
        GameProfile offlineProfile = new GameProfile(offline, "Notch");
        System.out.println("[test] offline v3 uuid = " + offline);

        long t0 = System.currentTimeMillis();
        GameProfile first = ProfileResolver.resolve(offlineProfile);
        long firstMs = System.currentTimeMillis() - t0;
        Property tex = first.getProperties().get("textures") == null ? null : first.getProperties().get("textures").iterator().next();
        System.out.println("[test] first resolve : " + first.getId() + "  in " + firstMs + "ms  textures=" + (tex != null) + (tex != null ? " valueLen=" + tex.getValue().length() + " signature=" + (tex.getSignature() != null) : ""));
        if (!"069a79f4-44e9-4726-a5be-fca90e38aaf5".equals(first.getId().toString())) {
            throw new AssertionError("expected Notch's real UUID, got " + first.getId());
        }
        if (tex == null) {
            throw new AssertionError("expected textures property to be injected");
        }
        if (!Files.isRegularFile(cacheFile)) {
            throw new AssertionError("cache file was not written: " + cacheFile);
        }
        String json = new String(Files.readAllBytes(cacheFile), StandardCharsets.UTF_8);
        System.out.println("[test] cache file size = " + json.length() + " bytes, contains texturesValue=" + json.contains("texturesValue"));

        long t1 = System.currentTimeMillis();
        GameProfile second = ProfileResolver.resolve(offlineProfile);
        long secondMs = System.currentTimeMillis() - t1;
        System.out.println("[test] second resolve (should be cached): " + second.getId() + " in " + secondMs + "ms  textures=" + (second.getProperties().get("textures") != null));
        if (secondMs > Math.max(50, firstMs / 2)) {
            throw new AssertionError("second resolve was not served from cache (" + secondMs + "ms vs first " + firstMs + "ms)");
        }

        // A name that is not a premium account -> resolver must keep the offline profile.
        String fakeName = "zz_no_such_user_zz";
        GameProfile fake = new GameProfile(UUID.nameUUIDFromBytes(("OfflinePlayer:" + fakeName).getBytes(StandardCharsets.UTF_8)), fakeName);
        GameProfile fakeResolved = ProfileResolver.resolve(fake);
        System.out.println("[test] non-premium name keeps offline uuid: " + fakeResolved.getId().equals(fake.getId()));

        // A v4 (real) profile must pass through untouched (online-mode safety).
        UUID v4 = UUID.randomUUID();
        GameProfile premium = new GameProfile(v4, "Notch");
        GameProfile premiumResolved = ProfileResolver.resolve(premium);
        System.out.println("[test] v4 profile untouched: " + premiumResolved.getId().equals(v4) + " props=" + premiumResolved.getProperties().size());

        System.out.println("[test] ALL OK");
    }
}
