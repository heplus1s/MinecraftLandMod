package dev.jdguo.land.protect;

import dev.jdguo.land.api.HouseholdAccess;
import dev.jdguo.land.api.LandApi;
import dev.jdguo.land.claim.ClaimMap;
import dev.jdguo.land.claim.GovernmentOwner;
import dev.jdguo.land.config.LandConfig;
import dev.jdguo.land.message.LandMessages;
import dev.jdguo.land.world.ClaimSavedData;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.block.BedBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameMode;
import net.minecraft.world.World;
import org.jetbrains.annotations.Nullable;

public final class ClaimProtection {
   private static final long MESSAGE_GAP_TICKS = 40L;
   private static final Map<UUID, Long> LAST_MESSAGE = new HashMap<>();
   private static volatile LandApi.WarBreak warBreak;
   private static volatile LandApi.OccupationBuildGuard occupationBuild;

   public static synchronized boolean registerWarBreak(LandApi.WarBreak var0) {
      if (var0 != null && warBreak == null) {
         warBreak = var0;
         return true;
      } else {
         return false;
      }
   }

   public static synchronized boolean registerOccupationBuildGuard(LandApi.OccupationBuildGuard var0) {
      if (var0 != null && occupationBuild == null) {
         occupationBuild = var0;
         return true;
      } else {
         return false;
      }
   }

   public static boolean occupationDeniesPlacement(ServerWorld var0, ServerPlayerEntity var1, BlockPos var2) {
      LandApi.OccupationBuildGuard var3 = occupationBuild;
      if (var3 != null && var0 != null && var1 != null && var1.getWorld() == var0 && !var1.getClass().getName().equals("carpet.patches.EntityPlayerMPFake")) {
         try {
            MinecraftServer var4 = var0.getServer();
            if (var4 != null && var4.isOnThread() && var1.getServer() == var4 && var1.isAlive() && var4.getPlayerManager().getPlayer(var1.getUuid()) == var1) {
               UUID var5 = LandApi.getClaimOwner(var0, var2);
               if (var5 == null || !var5.equals(var1.getUuid()) || GovernmentOwner.is(var5)) {
                  return false;
               } else {
                  return !var3.deny(var1, var0, var2.toImmutable())
                     ? false
                     : var1.getWorld() == var0 && var4.getPlayerManager().getPlayer(var5) == var1 && var5.equals(LandApi.getClaimOwner(var0, var2));
               }
            } else {
               return false;
            }
         } catch (LinkageError | RuntimeException var6) {
            return false;
         }
      } else {
         return false;
      }
   }

   private ClaimProtection() {
   }

   public static void register() {
      PlayerBlockBreakEvents.BEFORE.register((var0, var1, var2, var3, var4) -> {
         if (!var0.isClient() && var1 instanceof ServerPlayerEntity var5) {
            if (allows(var5, var2)) {
               return true;
            } else if (allowsWarBreak(var0, var5, var2, var3, var4)) {
               return true;
            } else {
               tell(var5);
               return false;
            }
         } else {
            return true;
         }
      });
      UseBlockCallback.EVENT.register(ClaimProtection::onUseBlock);
      UseEntityCallback.EVENT.register((var0, var1, var2, var3, var4) -> {
         if (!var1.isClient() && var0 instanceof ServerPlayerEntity var5) {
            if (!ContainerInteraction.isInventoryEntity(var3)) {
               return ActionResult.PASS;
            } else if (allows(var5, var3.getBlockPos())) {
               return ActionResult.PASS;
            } else {
               tell(var5);
               return ActionResult.FAIL;
            }
         } else {
            return ActionResult.PASS;
         }
      });
      ServerPlayConnectionEvents.DISCONNECT.register((var0, var1) -> LAST_MESSAGE.remove(var0.player.getUuid()));
   }

   private static boolean allowsWarBreak(World var0, ServerPlayerEntity var1, BlockPos var2, BlockState var3, @Nullable BlockEntity var4) {
      LandApi.WarBreak var5 = warBreak;
      if (var5 != null && var0 instanceof ServerWorld var6 && var4 == null && var3 != null && !var3.isAir() && !var3.hasBlockEntity()) {
         try {
            if (LandConfig.botWarBreakEnabled() && var1.getWorld() == var6 && ordinaryWarAttacker(var6, var1)) {
               UUID var7 = LandApi.getClaimOwner(var6, var2);
               if (var7 != null && !GovernmentOwner.is(var7) && !var7.equals(var1.getUuid())) {
                  ServerPlayerEntity var8 = var6.getServer().getPlayerManager().getPlayer(var7);
                  if (!ordinaryCarpetBot(var6, var8) || !breakStateMatches(var6, var2, var3)) {
                     return false;
                  } else {
                     return !var5.allow(var1, var6, var2.toImmutable(), var7, var3)
                        ? false
                        : ordinaryWarAttacker(var6, var1)
                           && ordinaryCarpetBot(var6, var8)
                           && var1.getWorld() == var6
                           && var7.equals(LandApi.getClaimOwner(var6, var2))
                           && breakStateMatches(var6, var2, var3);
                  }
               } else {
                  return false;
               }
            } else {
               return false;
            }
         } catch (LinkageError | RuntimeException var9) {
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean ordinaryWarAttacker(ServerWorld var0, @Nullable ServerPlayerEntity var1) {
      return ordinaryConnectedSurvival(var0, var1) && (var1.getClass() == ServerPlayerEntity.class || exactCarpet(var1));
   }

   private static boolean ordinaryCarpetBot(ServerWorld var0, @Nullable ServerPlayerEntity var1) {
      return ordinaryConnectedSurvival(var0, var1) && exactCarpet(var1);
   }

   private static boolean ordinaryConnectedSurvival(ServerWorld var0, @Nullable ServerPlayerEntity var1) {
      MinecraftServer var2 = var0.getServer();
      return var1 != null
         && var2 != null
         && var2.isOnThread()
         && var1.getServer() == var2
         && var2.getPlayerManager().getPlayer(var1.getUuid()) == var1
         && var1.isAlive()
         && var1.interactionManager.getGameMode() == GameMode.SURVIVAL
         && !var2.getPlayerManager().isOperator(var1.getGameProfile())
         && !var1.hasPermissionLevel(1);
   }

   private static boolean exactCarpet(ServerPlayerEntity var0) {
      return var0.getClass().getName().equals("carpet.patches.EntityPlayerMPFake");
   }

   private static boolean breakStateMatches(ServerWorld var0, BlockPos var1, BlockState var2) {
      return var0.getChunkManager().isChunkLoaded(var1.getX() >> 4, var1.getZ() >> 4)
         && var0.getBlockState(var1).equals(var2)
         && var0.getBlockEntity(var1) == null
         && !ContainerInteraction.isContainer(var0, var1, var2);
   }

   private static ActionResult onUseBlock(PlayerEntity var0, World var1, Hand var2, BlockHitResult var3) {
      if (!var1.isClient() && var0 instanceof ServerPlayerEntity var4) {
         BlockPos var5 = var3.getBlockPos();
         BlockState var6 = var1.getBlockState(var5);
         ItemStack var7 = var0.getStackInHand(var2);
         boolean var8 = var7.getItem() instanceof BlockItem;
         boolean var9 = ContainerInteraction.isContainer(var1, var5, var6);
         if (!var9 || var0.isSneaking() && var8) {
            if (var8) {
               ItemPlacementContext var18 = new ItemPlacementContext(var0, var2, var7, var3);
               BlockPos var11 = var18.getBlockPos();
               BlockItem var12 = (BlockItem)var7.getItem();
               boolean var13 = var12.getBlock() instanceof BedBlock;
               Block var16;
               BlockState var10000;
               if ((var16 = var12.getBlock()) instanceof ChestBlock) {
                  ChestBlock var15 = (ChestBlock)var16;
                  var10000 = var15.getPlacementState(var18);
               } else {
                  var10000 = null;
               }

               BlockState var14 = var10000;
               boolean var17 = var14 != null && var14.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE;
               if (!allowsPlacement(var4, var11)
                  || var13 && !allowsPlacement(var4, var11.offset(var0.getHorizontalFacing()))
                  || var17 && !allowsPlacement(var4, var11.offset(ChestBlock.getFacing(var14)))) {
                  tell(var4);
                  return ActionResult.FAIL;
               }
            }

            return ActionResult.PASS;
         } else {
            boolean var10 = var6.getBlock() instanceof ChestBlock && var6.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE;
            if (allows(var4, var5) && (!var10 || allows(var4, var5.offset(ChestBlock.getFacing(var6))))) {
               return ActionResult.PASS;
            } else {
               tell(var4);
               return ActionResult.FAIL;
            }
         }
      } else {
         return ActionResult.PASS;
      }
   }

   public static boolean allowsPlacement(ServerPlayerEntity actor, BlockPos pos) {
      if(allows(actor,pos)) return true;
      return actor.getWorld() instanceof ServerWorld world
         && actor.getServer()!=null && actor.getServer().isOnThread()
         && actor.getServer().getPlayerManager().getPlayer(actor.getUuid())==actor && actor.isAlive()
         && !occupationDeniesPlacement(world,actor,pos)
         && LandApi.allowsConstructionPlacement(world,actor.getUuid(),pos);
   }

   public static boolean allows(ServerPlayerEntity var0, BlockPos var1) {
      World var3;
      if ((var3 = var0.getWorld()) instanceof ServerWorld) {
         ServerWorld var2 = (ServerWorld)var3;
         ClaimMap var4 = ClaimSavedData.get(var2.getServer()).claims();
         String var5 = var2.getRegistryKey().getValue().toString();
         return var4.allowsChange(
            var5,
            var1.getX(),
            var1.getZ(),
            var0.getUuid(),
            var0.hasPermissionLevel(2),
            (var1x, var2x) -> HouseholdAccess.member(var2.getServer(), var1x, var2x)
         );
      } else {
         return true;
      }
   }

   public static void filterExplosion(ServerWorld var0, @Nullable LivingEntity var1, List<BlockPos> var2) {
      UUID var3 = null;
      boolean var4 = false;
      if (var1 instanceof PlayerEntity var5) {
         var3 = var5.getUuid();
         var4 = var5.hasPermissionLevel(2);
      }

      ClaimMap var6 = ClaimSavedData.get(var0.getServer()).claims();
      String var7 = var0.getRegistryKey().getValue().toString();
      UUID var8 = var3;
      boolean var9 = var4;
      var2.removeIf(
         var5x -> !var6.allowsChange(var7, var5x.getX(), var5x.getZ(), var8, var9, (var1xx, var2xx) -> HouseholdAccess.member(var0.getServer(), var1xx, var2xx))
      );
   }

   private static void tell(ServerPlayerEntity var0) {
      World var2;
      if ((var2 = var0.getWorld()) instanceof ServerWorld) {
         ServerWorld var1 = (ServerWorld)var2;
         long var3 = var1.getTime();
         Long var5 = LAST_MESSAGE.get(var0.getUuid());
         if (var5 == null || var3 - var5 >= 40L) {
            LAST_MESSAGE.put(var0.getUuid(), var3);
            var0.sendMessage(LandMessages.chat("你不能在这里这样做。"), false);
         }
      }
   }
}
