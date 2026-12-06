package com.dzk678.itemlimiter.compat;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Soft dependency: the Create mixins are only applied when Create is installed.
 * <p>
 * Runs while mixin configs load, before any mod class (or our {@code PlatformHelper} service) is safe to use, so it asks
 * the loader directly and reflectively: Fabric's {@code FabricLoader}, or NeoForge's {@code LoadingModList}.
 */
public final class CreateMixinPlugin implements IMixinConfigPlugin {
    private boolean createPresent;

    @Override
    public void onLoad(String mixinPackage) {
        createPresent = isLoaded("create");
    }

    static boolean isLoaded(String modId) {
        ClassLoader cl = CreateMixinPlugin.class.getClassLoader();
        try {
            Class<?> fabric = Class.forName("net.fabricmc.loader.api.FabricLoader", false, cl);
            Object loader = fabric.getMethod("getInstance").invoke(null);
            return (Boolean) fabric.getMethod("isModLoaded", String.class).invoke(loader, modId);
        } catch (ClassNotFoundException ignored) {
            // not Fabric
        } catch (ReflectiveOperationException e) {
            return false;
        }
        try {
            Class<?> neo = Class.forName("net.neoforged.fml.loading.LoadingModList", false, cl);
            Object mods = neo.getMethod("get").invoke(null);
            return mods != null && neo.getMethod("getModFileById", String.class).invoke(mods, modId) != null;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return createPresent;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
