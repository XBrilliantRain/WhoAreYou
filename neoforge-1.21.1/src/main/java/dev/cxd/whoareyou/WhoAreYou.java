package dev.cxd.whoareyou;

import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;

/**
 * WhoAreYou (NeoForge 1.21.1 port with skin + cache).
 *
 * On offline-mode (online-mode=false) servers, vanilla assigns every player a
 * name-derived offline UUID (v3). This mod resolves the player's real Mojang
 * UUID by username and injects the matching skin textures, with a local cache
 * so repeated logins do not hit Mojang's APIs.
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
