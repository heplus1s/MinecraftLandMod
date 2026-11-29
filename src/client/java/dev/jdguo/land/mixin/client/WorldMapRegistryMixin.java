package dev.jdguo.land.mixin.client;

import dev.jdguo.land.client.xaero.WorldMapClaimHighlighter;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xaero.map.highlight.AbstractHighlighter;
import xaero.map.highlight.HighlighterRegistry;

@Environment(EnvType.CLIENT)
@Mixin(
   value = {HighlighterRegistry.class},
   remap = false
)
public class WorldMapRegistryMixin {
   @Inject(
      method = {"end"},
      at = {@At("HEAD")},
      remap = false
   )
   private void landmod$registerClaims(CallbackInfo ci) {
      HighlighterRegistry registry = (HighlighterRegistry)(Object)this;

      for (AbstractHighlighter highlighter : registry.getHighlighters()) {
         if (highlighter instanceof WorldMapClaimHighlighter) {
            return;
         }
      }

      registry.register(new WorldMapClaimHighlighter());
   }
}
