package com.dzk678.itemlimiter.mixin;

import com.dzk678.itemlimiter.tracking.LimitManager;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Dropped item destroyed by damage (lava, fire, cactus, explosions, anvils...) or despawning. Runs before
 * {@code discard()}, and frees nested items too (a burning shulker box frees the Mace inside it).
 */
@Mixin(ItemEntity.class)
public abstract class ItemEntityMixin extends Entity {
    @Shadow
    public abstract ItemStack getItem();

    protected ItemEntityMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Inject(method = "hurt", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/ItemEntity;discard()V"))
    private void itemlimiter$destroyedByDamage(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (!this.level().isClientSide) {
            LimitManager.onDestroyed(this.getItem(), "damage (" + source.getMsgId() + ")");
        }
    }

    /**
     * Every {@code discard()} in {@code tick}: the despawn timer (vanilla {@code age >= 6000}, NeoForge
     * {@code age >= lifespan} after {@code ItemExpireEvent}) and the empty-stack cleanup, which is a no-op here.
     */
    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/ItemEntity;discard()V"))
    private void itemlimiter$despawned(CallbackInfo ci) {
        if (!this.level().isClientSide && !this.getItem().isEmpty()) {
            LimitManager.onDestroyed(this.getItem(), "despawn");
        }
    }
}
