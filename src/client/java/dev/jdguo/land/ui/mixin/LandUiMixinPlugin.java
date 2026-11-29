package dev.jdguo.land.ui.mixin;

import java.util.List;
import java.util.Set;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

@Environment(EnvType.CLIENT)
public final class LandUiMixinPlugin implements IMixinConfigPlugin {
   @Override
   public void onLoad(String mixinPackage) {
   }

   @Override
   public String getRefMapperConfig() {
      return null;
   }

   @Override
   public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
      String name = mixinClassName.substring(mixinClassName.lastIndexOf(46) + 1);
      if (name.startsWith("GuiMinimap") || name.startsWith("Minimap")) {
         return FabricLoader.getInstance().isModLoaded("xaerominimap");
      } else {
         return !name.startsWith("GuiMap") && !name.startsWith("WorldMap") ? true : FabricLoader.getInstance().isModLoaded("xaeroworldmap");
      }
   }

   @Override
   public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
   }

   @Override
   public List<String> getMixins() {
      return null;
   }

   @Override
   public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
   }

   @Override
   public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
   }
}
