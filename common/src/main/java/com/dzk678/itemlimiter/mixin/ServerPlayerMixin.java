package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.tracking.TrackingEvents;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Container close (both the client packet and server-side {@code closeContainer()} end up here), on every loader. */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
    @Inject(method = "doCloseContainer", at = @At("HEAD"))
    private void itemlimiter$onCloseContainer(CallbackInfo ci) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        TrackingEvents.onContainerClose(self, self.containerMenu);
    }
}
