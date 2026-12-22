package dev.blick;

import java.util.List;
import java.util.Set;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Do not resolve optional Xaero classes in standalone installs or dedicated servers. */
public final class BlickMixinPlugin implements IMixinConfigPlugin {
    @Override public List<String> getMixins() {
        var loader=FabricLoader.getInstance();
        return loader.getEnvironmentType()==EnvType.CLIENT && loader.isModLoaded("xaerominimap")
                ? List.of("MinimapMixin","MinimapScreenMixin") : List.of();
    }
    @Override public void onLoad(String pkg) {}
    @Override public String getRefMapperConfig(){return null;}
    @Override public boolean shouldApplyMixin(String target,String mixin){return true;}
    @Override public void acceptTargets(Set<String> own,Set<String> others) {}
    @Override public void preApply(String name,ClassNode target,String mixin,IMixinInfo info) {}
    @Override public void postApply(String name,ClassNode target,String mixin,IMixinInfo info) {}
}
