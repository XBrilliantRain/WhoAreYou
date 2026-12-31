package dev.cxd.whoareyou;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Turns the offline profile vanilla creates on an offline-mode server into the
 * player's real Mojang profile (real UUID + skin textures), when one exists.
 */
public final class ProfileResolver {
    private static final Logger LOGGER = LoggerFactory.getLogger("WhoAreYou");

    private ProfileResolver() {
    }

    /**
     * @param offlineProfile the profile vanilla built (offline UUID v3, no properties)
     * @return the same instance when nothing should change, otherwise a new profile with the real UUID / skin
     */
    public static GameProfile resolve(GameProfile offlineProfile) {
        try {
            if (offlineProfile == null || offlineProfile.getId() == null) {
                return offlineProfile;
            }
            // Mojang account UUIDs are v4; only offline (v3, name-derived) profiles are candidates.
            if (offlineProfile.getId().version() != 3) {
                return offlineProfile;
            }
            String name = offlineProfile.getName();
            MojangProfileService.Entry entry = MojangProfileService.resolve(name);
            if (entry == null || entry.uuid == null) {
                return offlineProfile;
            }

            UUID realUuid = UUID.fromString(entry.uuid);
            if (realUuid.equals(offlineProfile.getId())) {
                return offlineProfile;
            }

            GameProfile real = new GameProfile(realUuid, name);
            real.getProperties().putAll(offlineProfile.getProperties());
            if (entry.texturesValue != null) {
                Property textures = entry.texturesSignature != null
                        ? new Property("textures", entry.texturesValue, entry.texturesSignature)
                        : new Property("textures", entry.texturesValue);
                real.getProperties().put("textures", textures);
            }
            LOGGER.info("[WhoAreYou] '{}' joined with premium UUID {} ({})", name, realUuid,
                    entry.texturesValue != null ? "skin applied" : "no skin available");
            return real;
        } catch (Throwable t) {
            LOGGER.warn("[WhoAreYou] Profile resolution failed, keeping offline profile: {}", t.toString());
            return offlineProfile;
        }
    }
}
