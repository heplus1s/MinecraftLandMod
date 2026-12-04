package dev.jdguo.land.mixin;

import dev.jdguo.land.protect.ClaimProtection;
import net.minecraft.block.BedBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.TallBlockItem;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

@Mixin({BlockItem.class})
abstract class BlockItemPlacementMixin {
   @Inject(
      method = {"place(Lnet/minecraft/item/ItemPlacementContext;)Lnet/minecraft/util/ActionResult;"},
      at = {@At(
         value = "INVOKE",
         target = "Lnet/minecraft/item/BlockItem;place(Lnet/minecraft/item/ItemPlacementContext;Lnet/minecraft/block/BlockState;)Z"
      )},
      cancellable = true,
      locals = LocalCapture.CAPTURE_FAILHARD
   )
   private void landmod$occupationPlacement(ItemPlacementContext var1, CallbackInfoReturnable<ActionResult> var2, ItemPlacementContext var3, BlockState var4) {
      World var6;
      if ((var6 = var3.getWorld()) instanceof ServerWorld) {
         ServerWorld var5 = (ServerWorld)var6;
         PlayerEntity var8;
         if ((var8 = var3.getPlayer()) instanceof ServerPlayerEntity) {
            ServerPlayerEntity var7 = (ServerPlayerEntity)var8;
            BlockPos var9 = var3.getBlockPos();
            Block var10 = var4.getBlock();
            BlockPos var11 = var10 instanceof BedBlock ? var9.offset(var4.get(BedBlock.FACING)) : ((Object)this instanceof TallBlockItem ? var9.up() : null);
            if (!ClaimProtection.allowsPlacement(var7, var9) || var11 != null && !ClaimProtection.allowsPlacement(var7, var11) || ClaimProtection.occupationDeniesPlacement(var5, var7, var9) || var11 != null && ClaimProtection.occupationDeniesPlacement(var5, var7, var11)) {
               var7.sendMessage(Text.literal("这处领地正被临时占领，暂时不能放置新方块。"), true);
               var2.setReturnValue(ActionResult.FAIL);
            }

            return;
         }
      }
   }
}
