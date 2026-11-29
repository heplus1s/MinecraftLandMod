package dev.jdguo.land.ui.mixin;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.gui.Drawable;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.Selectable;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Environment(EnvType.CLIENT)
@Mixin({Screen.class})
public interface ScreenInvoker {
   @Invoker("addDrawableChild")
   <T extends Element & Drawable & Selectable> T landui$addDrawableChild(T var1);
}
