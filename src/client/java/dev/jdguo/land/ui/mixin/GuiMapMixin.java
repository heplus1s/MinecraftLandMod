package dev.jdguo.land.ui.mixin;

import dev.jdguo.land.client.ClaimDisplayPreferences;
import dev.jdguo.land.ui.ClientLandDimensions;
import dev.jdguo.land.ui.ClientWorldContext;
import dev.jdguo.land.ui.LandBoardScreen;
import dev.jdguo.land.ui.LandManageScreen;
import dev.jdguo.land.ui.LandPick;
import dev.jdguo.land.ui.LandQuotes;
import dev.jdguo.land.ui.LandTradeClient;
import dev.jdguo.land.ui.MapSelectionPanel;
import dev.jdguo.land.ui.OwnerColorScreen;
import dev.jdguo.land.ui.PersonalLandScreen;
import dev.jdguo.land.ui.xaero.CurrentMapDimension;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.registry.RegistryKey;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xaero.map.MapProcessor;
import xaero.map.gui.GuiMap;
import xaero.map.world.MapDimension;
import xaero.map.world.MapWorld;

@Environment(EnvType.CLIENT)
@Mixin(
   value = {GuiMap.class},
   remap = false
)
public class GuiMapMixin {
   private int landui$left;
   private int landui$top;
   private boolean landui$toolbarVisible;
   private ButtonWidget landui$toggleButton;
   private ButtonWidget landui$clearButton;
   private ButtonWidget landui$displayButton;
   private CurrentMapDimension.View landui$view;

   private boolean landui$checkView() {
      CurrentMapDimension.View now = CurrentMapDimension.view(((GuiMap)(Object)this).getMapProcessor());
      if (now != null && now.equals(this.landui$view)) {
         return true;
      } else {
         LandPick.clear();
         this.landui$view = now;
         return false;
      }
   }

   private void landui$run(Runnable action) {
      if (this.landui$checkView()) {
         MapProcessor processor = ((GuiMap)(Object)this).getMapProcessor();
         MapWorld map = processor.getMapWorld();
         MapDimension dimension = map == null ? null : map.getCurrentDimension();
         String resolved = dimension == null ? null : CurrentMapDimension.resolve(dimension.getDimId(), processor);
         if (resolved != null && !LandPick.selected().stream().anyMatch(key -> !key.dimension().equals(resolved))) {
            action.run();
         } else {
            LandPick.clear();
            LandQuotes.notice("当前显示的地图不是已确认的当前世界自动地图，已清除旧选区，未提交交易。");
         }
      }
   }

   @Inject(
      method = {"render"},
      at = {@At("HEAD")},
      remap = true
   )
   private void landui$viewChanged(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
      this.landui$checkView();
   }

   @Inject(
      method = {"init"},
      at = {@At("RETURN")},
      remap = true
   )
   private void landui$buttons(CallbackInfo ci) {
      GuiMap screen = (GuiMap)(Object)this;
      this.landui$toolbarVisible = false;
      ArrayList<MapSelectionPanel.Rect> occupied = new ArrayList<>();

      for (Element child : screen.children()) {
         if (child instanceof ClickableWidget w && w.visible) {
            occupied.add(new MapSelectionPanel.Rect(w.getX(), w.getY(), w.getWidth(), w.getHeight()));
         }
      }

      MapSelectionPanel.Rect panel = MapSelectionPanel.place(screen.width, screen.height, occupied);
      if (panel != null) {
         this.landui$left = panel.x();
         this.landui$top = panel.y();
         this.landui$toolbarVisible = true;
         screen.addButton(
            ButtonWidget.builder(Text.literal("我的领地"), button -> this.landui$run(() -> MinecraftClient.getInstance().setScreen(new PersonalLandScreen(screen))))
               .dimensions(this.landui$left, this.landui$top + 48, 100, 20)
               .build()
         );
         if (LandQuotes.canManage()) {
            screen.addButton(ButtonWidget.builder(Text.literal("管理员"), button -> {
               if (LandQuotes.canManage()) {
                  MinecraftClient.getInstance().setScreen(new LandManageScreen(screen));
               }
            }).dimensions(this.landui$left + 104, this.landui$top + 48, 48, 20).build());
         }

         this.landui$toggleButton = ButtonWidget.builder(Text.literal("选地关"), button -> LandPick.toggle())
            .dimensions(this.landui$left, this.landui$top, 48, 20)
            .build();
         screen.addButton(this.landui$toggleButton);
         screen.addButton(ButtonWidget.builder(Text.literal(LandPick.mode() == LandPick.Mode.PARCEL ? "宗地" : "区块"), button -> {
            LandPick.toggleMode();
            button.setMessage(Text.literal(LandPick.mode() == LandPick.Mode.PARCEL ? "宗地" : "区块"));
         }).dimensions(this.landui$left + 52, this.landui$top, 48, 20).build());
         screen.addButton(
            ButtonWidget.builder(Text.literal("购买"), button -> this.landui$run(() -> LandTradeClient.buy(MinecraftClient.getInstance())))
               .dimensions(this.landui$left, this.landui$top + 24, 48, 20)
               .build()
         );
         screen.addButton(
            ButtonWidget.builder(Text.literal("出售"), button -> this.landui$run(() -> LandTradeClient.sell(MinecraftClient.getInstance())))
               .dimensions(this.landui$left + 52, this.landui$top + 24, 48, 20)
               .build()
         );
         this.landui$clearButton = ButtonWidget.builder(Text.literal("清空选区"), button -> {
            LandPick.clear();
            LandQuotes.clearNotice();
         }).dimensions(this.landui$left + 104, this.landui$top + 24, 48, 20).build();
         screen.addButton(this.landui$clearButton);
         this.landui$displayButton = ButtonWidget.builder(Text.literal("隐藏领地"), button -> ClaimDisplayPreferences.toggle())
            .dimensions(this.landui$left, this.landui$top + 72, 74, 20)
            .build();
         screen.addButton(this.landui$displayButton);
         screen.addButton(
            ButtonWidget.builder(Text.literal("我的配色"), button -> MinecraftClient.getInstance().setScreen(new OwnerColorScreen(screen)))
               .dimensions(this.landui$left + 78, this.landui$top + 72, 74, 20)
               .build()
         );
         screen.addButton(
            ButtonWidget.builder(Text.literal("网格"), button -> MinecraftClient.getInstance().setScreen(new LandBoardScreen(screen)))
               .dimensions(this.landui$left + 104, this.landui$top, 48, 20)
               .build()
         );
      }
   }

   @Inject(
      method = {"mouseClicked"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = true
   )
   private void landui$pick(double mouseX, double mouseY, int button, CallbackInfoReturnable<Boolean> cir) {
      if (this.landui$toolbarVisible) {
         GuiMap screen = (GuiMap)(Object)this;
         MapSelectionPanel.Rect panel = new MapSelectionPanel.Rect(this.landui$left, this.landui$top, 152, 132);
         if (panel.contains(mouseX, mouseY)) {
            boolean enabledButton = false;

            for (Element child : screen.children()) {
               if (child instanceof ClickableWidget widget && widget.visible && widget.active && widget.isMouseOver(mouseX, mouseY)) {
                  enabledButton = true;
               }
            }

            if (MapSelectionPanel.consumePanelClick(button, enabledButton)) {
               cir.setReturnValue(true);
            }
         } else if (button == 0 && LandPick.active()) {
            for (Element childx : screen.children()) {
               if (childx.isMouseOver(mouseX, mouseY)) {
                  return;
               }
            }

            this.landui$checkView();
            GuiMapAccess access = (GuiMapAccess)screen;
            RegistryKey<World> dimension = access.land$dimension();
            if (dimension != null) {
               String resolved = CurrentMapDimension.resolve(dimension, screen.getMapProcessor());
               if (resolved == null) {
                  LandPick.clear();
                  LandQuotes.notice(ClientLandDimensions.rejectionMessage(MinecraftClient.getInstance(), dimension.getValue().toString()));
                  cir.setReturnValue(true);
               } else {
                  LandPick.click(resolved, access.land$blockX() >> 4, access.land$blockZ() >> 4);
                  if (ClientWorldContext.supported() && resolved.equals(ClientWorldContext.currentDimension(MinecraftClient.getInstance()))) {
                     LandPick.requireContext();
                  }

                  cir.setReturnValue(true);
               }
            }
         }
      }
   }

   @Inject(
      method = {"render"},
      at = {@At("RETURN")},
      remap = true
   )
   private void landui$label(DrawContext context, int mouseX, int mouseY, float delta, CallbackInfo ci) {
      if (this.landui$toolbarVisible) {
         TextRenderer renderer = MinecraftClient.getInstance().textRenderer;
         int count = LandPick.selected().size();
         this.landui$toggleButton.setMessage(Text.literal(LandPick.active() ? "选地开" : "选地关"));
         this.landui$clearButton.active = count > 0;
         this.landui$displayButton.setMessage(Text.literal(ClaimDisplayPreferences.visible() ? "隐藏领地" : "显示领地"));
         String state = (LandPick.active() ? "选地中" : "选地已关") + " · 已选 " + count + " 块";
         String position = MapSelectionPanel.selectionLocation(LandPick.selected());
         context.fill(this.landui$left, this.landui$top + 94, this.landui$left + 152, this.landui$top + 132, -585621461);
         context.drawTextWithShadow(renderer, renderer.trimToWidth(state, 148), this.landui$left + 2, this.landui$top + 96, count > 0 ? 16777072 : 16777215);
         context.drawTextWithShadow(renderer, renderer.trimToWidth(position, 148), this.landui$left + 2, this.landui$top + 108, 12312575);
         context.drawTextWithShadow(renderer, renderer.trimToWidth(LandQuotes.summary(), 148), this.landui$left + 2, this.landui$top + 120, 16771003);
         if (mouseX >= this.landui$left && mouseX < this.landui$left + 152 && mouseY >= this.landui$top + 94 && mouseY < this.landui$top + 132) {
            ArrayList<OrderedText> lines = new ArrayList<>();
            int maxWidth = Math.max(40, Math.min(240, ((GuiMap)(Object)this).width - 24));

            for (String line : List.of(
               state, position, "关闭选地不会清空选区；点击「清空选区」可全部取消。", "领地填色按所有者分配；金边为出售中；蓝色为当前选区。", "显示开关只影响本机大/小地图领地层，不隐藏选区或改变交易。", LandQuotes.summary()
            )) {
               lines.addAll(renderer.wrapLines(Text.literal(line), maxWidth));
            }

            List<OrderedText> fitted = MapSelectionPanel.limitTooltipLines(lines, ((GuiMap)(Object)this).height, 9 + 1, Text.literal("…内容较长，已省略").asOrderedText());
            context.drawOrderedTooltip(renderer, fitted, mouseX, mouseY);
         }
      }
   }
}
