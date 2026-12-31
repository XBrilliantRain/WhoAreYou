package dev.cxd.whoareyou.mixin;

import com.mojang.authlib.GameProfile;
import dev.cxd.whoareyou.ProfileResolver;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Vanilla builds the offline (name-derived, v3 UUID) profile in
 * ServerLoginPacketListenerImpl#createFakeProfile(GameProfile).
 * We replace its return value with the real Mojang profile when the name
 * belongs to a premium account.
 */
@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class ServerLoginPacketListenerImplMixin {

    @Inject(method = "createFakeProfile", at = @At("RETURN"), cancellable = true)
    private void whoareyou$useRealProfile(GameProfile profile, CallbackInfoReturnable<GameProfile> cir) {
        GameProfile original = cir.getReturnValue();
        if (original == null) {
            return;
        }
        GameProfile resolved = ProfileResolver.resolve(original);
        if (resolved != original) {
            cir.setReturnValue(resolved);
        }
    }
}
