package dev.cxd.whoareyou.mixin;

import com.mojang.authlib.GameProfile;
import dev.cxd.whoareyou.ProfileResolver;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * In 1.20.2+ the offline (or online) profile is handed to
 * ServerLoginPacketListenerImpl#startClientVerification(GameProfile).
 * We rewrite the argument right before verification/placement:
 * only profiles carrying an offline (v3) UUID are candidates, so online-mode
 * sessions are never touched.
 */
@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class ServerLoginPacketListenerImplMixin {

    @ModifyVariable(method = "startClientVerification", at = @At("HEAD"), argsOnly = true)
    private GameProfile whoareyou$useRealProfile(GameProfile profile) {
        return ProfileResolver.resolve(profile);
    }
}
