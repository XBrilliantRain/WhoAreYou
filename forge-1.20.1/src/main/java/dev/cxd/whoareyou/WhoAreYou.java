package dev.cxd.whoareyou;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

/**
 * WhoAreYou (Forge port).
 *
 * On offline-mode (online-mode=false) servers, vanilla assigns every player a
 * name-derived offline UUID (v3). This mod resolves the player's real Mojang
 * UUID by username (and, optionally, injects the matching skin textures), so
 * that existing worlds and mods that rely on real UUIDs keep working.
 *
 * Original Fabric mod "WhoAmI" by Calyren (CalinXD) - CC0-1.0.
 * https://modrinth.com/mod/who-am-i
 */
@Mod(WhoAreYou.MOD_ID)
public class WhoAreYou {
    public static final String MOD_ID = "whoareyou";

    public WhoAreYou() {
        MojangProfileService.init(FMLPaths.CONFIGDIR.get());
    }
}
