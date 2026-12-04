package dev.jdguo.land.api;

import dev.jdguo.land.claim.Claim;
import dev.jdguo.land.claim.ClaimKey;
import dev.jdguo.land.claim.ClaimMap;
import dev.jdguo.land.claim.GovernmentOwner;
import dev.jdguo.land.claim.NearbyOwners;
import dev.jdguo.land.claim.ParcelInfo;
import dev.jdguo.land.claim.SaleInfo;
import dev.jdguo.land.config.LandConfig;
import dev.jdguo.land.integration.ClaimGate;
import dev.jdguo.land.integration.ClaimGates;
import dev.jdguo.land.integration.LandEvents;
import dev.jdguo.land.integration.LandListener;
import dev.jdguo.land.protect.ClaimProtection;
import dev.jdguo.land.world.ClaimSavedData;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.WeakHashMap;
import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import org.jetbrains.annotations.Nullable;

public final class LandApi {
   private static final Map<ClaimMap, LandApi.OwnerIndex> OWNER_INDEXES = new WeakHashMap<>();
   private static volatile LandApi.WarCapture warCapture;
   private static volatile OfflineBotSaveProof offlineBotSaveProof;

   /** Registers a verifier for observed fake-player saves. Does not grant any capture right. */
   public static synchronized boolean registerOfflineBotSaveProof(OfflineBotSaveProof proof) {
      if (proof == null || offlineBotSaveProof != null) return false;
      offlineBotSaveProof = proof;
      return true;
   }
   private static volatile BeforeOwnerChange beforeOwnerChange;
   private static volatile AfterOwnerChange afterOwnerChange;

   public static synchronized boolean registerBeforeOwnerChange(BeforeOwnerChange hook) {
      if (hook == null || beforeOwnerChange != null) return false;
      beforeOwnerChange = hook;
      return true;
   }

   public static synchronized boolean registerAfterOwnerChange(AfterOwnerChange hook) {
      if (hook == null || afterOwnerChange != null) return false;
      afterOwnerChange = hook;
      return true;
   }

   /** Exact checkpoint comparison; null means no confirmed owner (never a permission grant). */
   public static @Nullable UUID confirmedClaimOwner(MinecraftServer server, String dimension, int chunkX, int chunkZ) {
      if (server == null || !server.isOnThread() || dimension == null || dimension.isBlank()) return null;
      return saved(server).confirmedClaimOwner(new ClaimKey(dimension, chunkX, chunkZ));
   }

   /** Tests the exact operation, chunk, parties and current ownership against one checkpoint. */
   public static boolean confirmedWarTransfer(MinecraftServer server, String dimension, int chunkX, int chunkZ,
                                              UUID priorOwner, UUID winner, UUID operation) {
      return server != null && server.isOnThread() && dimension != null && !dimension.isBlank()
          && priorOwner != null && winner != null && operation != null
          && saved(server).confirmedWarTransfer(priorOwner, winner, new ClaimKey(dimension, chunkX, chunkZ), operation);
   }

   private static String finishOwnerChange(String result, MinecraftServer server, ClaimKey key,
                                           UUID priorOwner, UUID winner, UUID operation, AfterOwnerChange after) {
      if (!"applied".equals(result) || after == null) return result;
      if (!confirmedWarTransfer(server, key.dimension(), key.chunkX(), key.chunkZ(), priorOwner, winner, operation)) {
         return "pending";
      }
      // Recovery may replay this notification. The recipient keys cleanup by operation.
      after.onOwnerChange(server, key.dimension(), key.chunkX(), key.chunkZ(), priorOwner, winner, operation);
      return result;
   }
   private static final ThreadLocal<Boolean> CAPTURING = new ThreadLocal<>();


   /** Register the authoritative war/occupation adapter. PEACEFUL must exclude active war, occupation,
    * pending capture and contested ownership for both parties and the target. Missing authority denies. */
   @FunctionalInterface public interface PeaceAuthority {
      ClaimMap.PeaceState state(MinecraftServer server, UUID seller, UUID buyer, String dimension, int x, int z);
   }
   /** Must verify an active project, exact blueprint/parties/deadline and contracted Bot identity.
    * Called at grant and every placement. Completion/cancellation must also call revokeConstructionPermit. */
   @FunctionalInterface public interface ConstructionContractAuthority {
      boolean active(MinecraftServer server, dev.jdguo.land.claim.ConstructionPermits.Permit permit);
   }
   private static volatile PeaceAuthority peaceAuthority;
   private static volatile ConstructionContractAuthority constructionAuthority;
   public static synchronized boolean registerPeaceAuthority(PeaceAuthority authority) {
      if(authority==null || peaceAuthority!=null) return false;
      peaceAuthority=authority; return true;
   }
   public static synchronized boolean registerConstructionContractAuthority(ConstructionContractAuthority authority) {
      if(authority==null || constructionAuthority!=null) return false;
      constructionAuthority=authority; return true;
   }
   public static ClaimMap.Result transferIndependentSingleChunkPeaceful(MinecraftServer server, UUID actor,
         UUID seller, UUID buyer, String buyerName, String dimension, int chunkX, int chunkZ, String reference) {
      if(server==null || !server.isOnThread())
         return new ClaimMap.Result(ClaimMap.Denial.INVALID_ARGUMENT,null,"thread");
      ClaimMap.Result result=claims(server).transferIndependentSingleChunkPeaceful(actor,seller,buyer,buyerName,
         dimension,chunkX,chunkZ,reference,LandConfig.maxClaimsPerPlayer(),
         () -> peaceAuthority==null ? ClaimMap.PeaceState.UNKNOWN :
            peaceAuthority.state(server,seller,buyer,dimension,chunkX,chunkZ));
      if(result.succeeded()) {
         saved(server).markDirty();
         dev.jdguo.land.network.ClaimSync.broadcast(server);
      }
      return result;
   }
   private static boolean validConstructionContract(MinecraftServer server,
         dev.jdguo.land.claim.ConstructionPermits.Permit permit) {
      try { return constructionAuthority!=null && constructionAuthority.active(server,permit); }
      catch(RuntimeException | LinkageError failure) { return false; }
   }
   /** Deadline uses overworld total world time (getTime), which survives reload. Bounds are inclusive. */
   public static boolean grantConstructionPermit(MinecraftServer server, String contractId, UUID owner,
         UUID contractor, String dimension, BlockPos min, BlockPos max, long expiresAtTick, String reference) {
      if(server==null || !server.isOnThread()) return false;
      var permit=new dev.jdguo.land.claim.ConstructionPermits.Permit(contractId,owner,contractor,dimension,
         min,max,expiresAtTick,reference);
      boolean granted=claims(server).constructionPermits().grant(claims(server),permit,server.getOverworld().getTime(),
         p -> validConstructionContract(server,p));
      if(granted) saved(server).markDirty();
      return granted;
   }
   public static boolean revokeConstructionPermit(MinecraftServer server,String contractId,String reason) {
      if(server==null || !server.isOnThread()) return false;
      boolean revoked=claims(server).constructionPermits().revoke(contractId,reason);
      if(revoked) saved(server).markDirty();
      return revoked;
   }
   public static String constructionPermitStatus(MinecraftServer server,String contractId) {
      if(server==null || !server.isOnThread()) return "unavailable";
      String status=claims(server).constructionPermits().status(claims(server),contractId,
         server.getOverworld().getTime(),p -> validConstructionContract(server,p));
      saved(server).markDirty();
      return status;
   }
   public static void tickConstructionPermits(MinecraftServer server) {
      if(server==null || !server.isOnThread()) return;
      if(claims(server).constructionPermits().refresh(claims(server),server.getOverworld().getTime(),
            p -> validConstructionContract(server,p))) saved(server).markDirty();
   }
   /** Placement only. Never use this for breaking, interaction, or general terrain permission. */
   public static boolean allowsConstructionPlacement(ServerWorld world, UUID contractor, BlockPos pos) {
      if(world==null || contractor==null || pos==null) return false;
      MinecraftServer server=world.getServer();
      if(server==null || !server.isOnThread() || server.getWorld(world.getRegistryKey())!=world
          || world.isOutOfHeightLimit(pos) || !world.getWorldBorder().contains(pos)
          || !world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)) return false;
      boolean allowed=claims(server).constructionPermits().allowsPlacement(claims(server),contractor,
         world.getRegistryKey().getValue().toString(),pos,world.getBlockState(pos).isReplaceable(),
         server.getOverworld().getTime(),p -> validConstructionContract(server,p));
      saved(server).markDirty();
      return allowed;
   }

   private LandApi() {
   }

   public static int[] nearbyOwnerCounts(MinecraftServer var0, String var1, int[] var2, int var3) {
      return nearbyIndex(var0, var1, var2, var3).count(var2);
   }

   public static long[] nearbyOwnedChunkWeights(MinecraftServer var0, String var1, int[] var2, int var3) {
      return nearbyIndex(var0, var1, var2, var3).weightedChunks(var2);
   }

   private static NearbyOwners.Index nearbyIndex(MinecraftServer var0, String var1, int[] var2, int var3) {
      if (var0 != null
         && var0.isOnThread()
         && var1 != null
         && var3 >= 0
         && var3 <= 128
         && var2 != null
         && var2.length != 0
         && var2.length <= 2048
         && var2.length % 2 == 0) {
         ClaimMap var4 = claims(var0);
         LandApi.OwnerIndex var5 = OWNER_INDEXES.get(var4);
         if (var5 == null || var5.revision() != var4.revision() || var5.radius() != var3 || !var5.dimension().equals(var1)) {
            List var6 = var4.all()
               .stream()
               .filter(var1x -> var1x.dimension().equals(var1))
               .map(var0x -> new NearbyOwners.Owned(var0x.chunkX(), var0x.chunkZ(), var0x.owner()))
               .toList();
            var5 = new LandApi.OwnerIndex(var4.revision(), var1, var3, new NearbyOwners.Index(var6, var3));
            OWNER_INDEXES.put(var4, var5);
         }

         return var5.index();
      } else {
         throw new IllegalArgumentException("pricing selection");
      }
   }

   public static boolean allowsActorChange(ServerPlayerEntity var0, BlockPos var1) {
      if (var0 != null && var1 != null) {
         MinecraftServer var2 = var0.getServer();
         return var2 != null
            && var2.isOnThread()
            && var2.getPlayerManager().getPlayer(var0.getUuid()) == var0
            && var0.isAlive()
            && ClaimProtection.allows(var0, var1);
      } else {
         return false;
      }
   }

   public static boolean allowsOwnerChange(ServerWorld var0, UUID var1, BlockPos var2) {
      if (var0 != null && var1 != null && !GovernmentOwner.is(var1) && var2 != null) {
         try {
            MinecraftServer var3 = var0.getServer();
            return var3 != null
                  && var3.isOnThread()
                  && var3.getWorld(var0.getRegistryKey()) == var0
                  && !var0.isOutOfHeightLimit(var2)
                  && var0.getWorldBorder().contains(var2)
                  && var0.getChunkManager().isChunkLoaded(var2.getX() >> 4, var2.getZ() >> 4)
               ? claims(var3)
                  .allowsChange(
                     var0.getRegistryKey().getValue().toString(),
                     var2.getX(),
                     var2.getZ(),
                     var1,
                     false,
                     (var1x, var2x) -> HouseholdAccess.member(var3, var1x, var2x)
                  )
               : false;
         } catch (LinkageError | RuntimeException var4) {
            return false;
         }
      } else {
         return false;
      }
   }

   @Nullable
   public static UUID getClaimOwner(ServerWorld var0, BlockPos var1) {
      try {
         if (var0 != null && var1 != null) {
            MinecraftServer var2 = var0.getServer();
            if (var2 != null
               && var2.isOnThread()
               && var2.getWorld(var0.getRegistryKey()) == var0
               && !var0.isOutOfHeightLimit(var1)
               && var0.getWorldBorder().contains(var1)
               && var0.getChunkManager().isChunkLoaded(var1.getX() >> 4, var1.getZ() >> 4)) {
               Claim var3 = claims(var2).get(var0.getRegistryKey().getValue().toString(), var1.getX() >> 4, var1.getZ() >> 4);
               return var3 == null ? null : var3.owner();
            } else {
               return null;
            }
         } else {
            return null;
         }
      } catch (LinkageError | RuntimeException var4) {
         return null;
      }
   }

   public static boolean registerWarBreak(LandApi.WarBreak var0) {
      return ClaimProtection.registerWarBreak(var0);
   }

   public static synchronized boolean registerWarCapture(LandApi.WarCapture var0) {
      if (var0 != null && warCapture == null) {
         warCapture = var0;
         return true;
      } else {
         return false;
      }
   }

   public static String transferBotClaimOwner(ServerPlayerEntity var0, ServerWorld var1, BlockPos var2, UUID var3, UUID var4) {
      LandApi.WarCapture var5 = warCapture;
      if (var5 != null
         && var0 != null
         && var1 != null
         && var2 != null
         && var3 != null
         && var4 != null
         && !GovernmentOwner.is(var3)
         && !GovernmentOwner.is(var0.getUuid())
         && !var3.equals(var0.getUuid())
         && !Boolean.TRUE.equals(CAPTURING.get())) {
         MinecraftServer var6 = var1.getServer();
         if (var6 != null
            && var6.isOnThread()
            && var0.getServer() == var6
            && var6.getWorld(var1.getRegistryKey()) == var1
            && var0.getWorld() == var1
            && var6.getPlayerManager().getPlayer(var0.getUuid()) == var0
            && var0.isAlive()) {
            CAPTURING.set(true);

            try {
               if (!LandConfig.botWarCaptureEnabled()) {
                  return "rejected:disabled";
               }

               BlockPos var7 = var2.toImmutable();
               ClaimKey var8 = new ClaimKey(var1.getRegistryKey().getValue().toString(), var7.getX() >> 4, var7.getZ() >> 4);
               ClaimSavedData var9 = saved(var6);
               String var10 = var9.warChunkReceipt(var3, var0.getUuid(), var8, var4);
               AfterOwnerChange after = afterOwnerChange;
               if (!var10.equals("missing")) {
                  return finishOwnerChange(var10, var6, var8, var3, var0.getUuid(), var4, after);
               }
               BeforeOwnerChange before = beforeOwnerChange;
               if (before == null || after == null) return "rejected:owner_change_hook";

               if (!verifiedCapturePriorOwner(var6, var3)) {
                  return "rejected:prior_owner_identity";
               }

               if (!var3.equals(getClaimOwner(var1, var7))) {
                  return "rejected:owner_or_chunk";
               }

               Claim var12 = var9.claims().get(var8.dimension(), var8.chunkX(), var8.chunkZ());
               if (var12 == null) {
                  return "rejected:owner_or_chunk";
               }

               UUID var13 = var12.parcelId();
               if (!var5.allow(var0, var1, var7, var3, var4)) {
                  return "rejected:proof";
               }

               BooleanSupplier sameScope = () -> verifiedCapturePriorOwner(var6, var3)
                     && var0.getWorld() == var1 && var0.isAlive()
                     && var6.getPlayerManager().getPlayer(var0.getUuid()) == var0
                     && var3.equals(getClaimOwner(var1, var7));
               if (sameScope.getAsBoolean()) {
                  UUID winner = var0.getUuid();
                  // Revalidate BotMod's signed/live conquest proof before staging the work fence:
                  // BotMod deliberately denies terrain work on parcels once they are fenced.
                  CapturePermit permit = new CapturePermit(var3, winner, var0.getGameProfile().getName(), var8, var13, var4,
                     () -> sameScope.getAsBoolean() && var5.allow(var0, var1, var7, var3, var4)
                        && sameScope.getAsBoolean()
                        && before.onOwnerChange(var6, var8.dimension(), var8.chunkX(), var8.chunkZ(), var3, winner, var4)
                        && sameScope.getAsBoolean());
                  return finishOwnerChange(var9.transferWarChunk(permit), var6, var8, var3, winner, var4, after);
               }
            } catch (LinkageError | RuntimeException var18) {
               return "pending";
            } finally {
               CAPTURING.remove();
            }

            return "rejected:scope_changed";
         } else {
            return "rejected:actor";
         }
      } else {
         return "rejected:scope";
      }
   }

   private static boolean verifiedCapturePriorOwner(MinecraftServer server, UUID owner) {
      ServerPlayerEntity present = server.getPlayerManager().getPlayer(owner);
      // A live human or an unverified fake is never eligible for the offline path.
      if (present != null) return verifiedCaptureBot(server, present);
      OfflineBotSaveProof proof = offlineBotSaveProof;
      return OfflineClaimOwnerGuard.allowsOfflineCapture(server.getSavePath(WorldSavePath.PLAYERDATA), owner,
            proof == null ? null : () -> proof.hasVerifiedFakeSaves(server, owner));
   }

   private static boolean verifiedCaptureBot(MinecraftServer var0, @Nullable ServerPlayerEntity var1) {
      return var1 != null
         && var1.getServer() == var0
         && var0.getPlayerManager().getPlayer(var1.getUuid()) == var1
         && var1.getClass().getName().equals("carpet.patches.EntityPlayerMPFake")
         && !var0.getPlayerManager().isOperator(var1.getGameProfile())
         && !var1.hasPermissionLevel(1);
   }

   public static boolean registerOccupationBuildGuard(LandApi.OccupationBuildGuard var0) {
      return ClaimProtection.registerOccupationBuildGuard(var0);
   }

   public static UUID governmentOwnerId() {
      return GovernmentOwner.ID;
   }

   @Nullable
   public static ParcelInfo governmentSaleScope(MinecraftServer var0, UUID var1, UUID var2) {
      if (var0 != null && var0.isOnThread() && var1 != null && var2 != null) {
         ServerPlayerEntity var3 = var0.getPlayerManager().getPlayer(var1);
         if (var3 != null && var3.hasPermissionLevel(2)) {
            ParcelInfo var4 = claims(var0).info(var2);
            return var4 != null && GovernmentOwner.is(var4.owner()) ? var4 : null;
         } else {
            return null;
         }
      } else {
         return null;
      }
   }

   public static List<ClaimKey> checkedInitialSelection(MinecraftServer var0, String var1, int[] var2) {
      if (var0 != null && var0.isOnThread()) {
         return List.copyOf(initialKeys(var0, var1, var2, true));
      } else {
         throw new IllegalArgumentException("thread");
      }
   }

   public static String initialGrantCheck(MinecraftServer var0, UUID var1, String var2, int[] var3) {
      if (var0 != null && var0.isOnThread() && var1 != null && !GovernmentOwner.is(var1)) {
         try {
            List var4 = initialKeys(var0, var2, var3, true);
            String var5 = claims(var0).checkInitialGrant(var4, var1, LandConfig.maxClaimsPerPlayer());
            return var5.equals("ok") ? "ok" : "rejected:" + var5;
         } catch (IllegalArgumentException var6) {
            return "rejected:" + var6.getMessage();
         }
      } else {
         return "rejected:thread_or_buyer";
      }
   }

   public static String initialGrant(MinecraftServer var0, UUID var1, String var2, int[] var3, String var4) {
      if (var0 != null && var0.isOnThread() && var1 != null && !GovernmentOwner.is(var1)) {
         if (var4 != null && !var4.isBlank() && var4.length() <= 160) {
            boolean var5 = !saved(var0).initialGrantStatus(var4).equals("missing");

            try {
               List<ClaimKey> var6 = initialKeys(var0, var2, var3, !var5);
               StringBuilder var7 = new StringBuilder(var1.toString()).append('|').append(var2);

               for (ClaimKey var8 : var6) {
                  var7.append('|').append(var8.chunkX()).append(',').append(var8.chunkZ());
               }

               return saved(var0).initialGrant(var1, var6, var7.toString(), var4);
            } catch (IllegalArgumentException var10) {
               return var5 ? "conflict" : "rejected:" + var10.getMessage();
            }
         } else {
            return "rejected:reference";
         }
      } else {
         return "rejected:thread_or_buyer";
      }
   }

   public static String initialGrantStatus(MinecraftServer var0, String var1) {
      return var0 != null && var0.isOnThread() ? saved(var0).initialGrantStatus(var1) : "pending";
   }

   private static List<ClaimKey> initialKeys(MinecraftServer var0, String var1, int[] var2, boolean var3) {
      if (var2 != null && var2.length != 0 && var2.length <= 2048 && var2.length % 2 == 0) {
         ServerWorld var4 = var0.getWorld(RegistryKey.of(RegistryKeys.WORLD, new Identifier(var1)));
         if (var4 == null && var3) {
            throw new IllegalArgumentException("dimension");
         } else {
            ArrayList var5 = new ArrayList();

            for (byte var6 = 0; var6 < var2.length; var6 += 2) {
               int var7 = var2[var6];
               int var8 = var2[var6 + 1];
               if (var3
                  && (
                     var7 < -1875000
                        || var7 >= 1875000
                        || var8 < -1875000
                        || var8 >= 1875000
                        || !var4.getWorldBorder().contains(new BlockPos(var7 * 16, 0, var8 * 16))
                        || !var4.getWorldBorder().contains(new BlockPos(var7 * 16 + 15, 0, var8 * 16 + 15))
                  )) {
                  throw new IllegalArgumentException("world_border");
               }

               var5.add(new ClaimKey(var1, var7, var8));
            }

            var5.sort(Comparator.comparingInt(ClaimKey::chunkX).thenComparingInt(ClaimKey::chunkZ));
            if (new HashSet(var5).size() != var5.size()) {
               throw new IllegalArgumentException("duplicate");
            } else {
               return var5;
            }
         }
      } else {
         throw new IllegalArgumentException("selection");
      }
   }

   public static String marketTransfer(MinecraftServer var0, UUID var1, UUID var2, String var3, UUID var4, String var5, int[] var6, boolean var7, String var8) {
      if (var0 != null && var0.isOnThread()) {
         if (var1 == null || var2 == null || var4 == null || var8 == null || var8.isBlank() || var8.length() > 160 || var1.equals(var2)) {
            return "rejected:SELF";
         } else if (var8.startsWith("bot-war:")) {
            return "rejected:reference";
         } else {
            try {
               return saved(var0).marketTransfer(var1, var2, var3, var4, initialKeys(var0, var5, var6, false), var7, var8);
            } catch (IllegalArgumentException var9) {
               return "pending";
            }
         }
      } else {
         return "pending";
      }
   }

   @Nullable
   public static ParcelInfo parcel(MinecraftServer var0, UUID var1) {
      return claims(var0).info(var1);
   }

   @Nullable
   public static ParcelInfo parcelAt(MinecraftServer var0, String var1, int var2, int var3) {
      Claim var4 = claims(var0).get(var1, var2, var3);
      return var4 == null ? null : claims(var0).info(var4.parcelId());
   }

   @Nullable
   public static ParcelInfo parcelAtBlock(MinecraftServer var0, String var1, int var2, int var3) {
      return parcelAt(var0, var1, var2 >> 4, var3 >> 4);
   }

   @Nullable
   public static Claim claimAt(MinecraftServer var0, String var1, int var2, int var3) {
      return claims(var0).get(var1, var2, var3);
   }

   public static List<ParcelInfo> parcelsOf(MinecraftServer var0, UUID var1) {
      return claims(var0).parcelsOwnedBy(var1);
   }

   public static List<SaleInfo> sales(MinecraftServer var0) {
      return claims(var0).sales();
   }

   public static int chunkCount(MinecraftServer var0, UUID var1) {
      return claims(var0).parcelChunkCount(var1);
   }

   public static long blockCount(MinecraftServer var0, UUID var1) {
      return claims(var0).parcelBlockCount(var1);
   }

   public static int ownedChunkCount(MinecraftServer var0, UUID var1) {
      return claims(var0).countOwned(var1);
   }

   public static int ownedParcelCount(MinecraftServer var0, UUID var1) {
      return claims(var0).countParcelsOwned(var1);
   }

   public static NbtCompound parcelFlags(MinecraftServer var0, UUID var1) {
      return claims(var0).copyParcelFlags(var1);
   }

   public static boolean putParcelFlag(MinecraftServer var0, UUID var1, String var2, NbtElement var3) {
      return saved(var0).putParcelFlag(var1, var2, var3);
   }

   public static void putChunkFlag(MinecraftServer var0, Claim var1, String var2, NbtElement var3) {
      saved(var0).putFlag(var1, var2, var3);
   }

   public static ClaimMap.Result transferParcel(MinecraftServer var0, UUID var1, UUID var2, UUID var3, String var4, String var5) {
      Objects.requireNonNull(var1, "actor");
      Objects.requireNonNull(var2, "parcel");
      Objects.requireNonNull(var3, "newOwner");
      return saved(var0).transferParcel(var1, var2, var3, var4, LandConfig.maxClaimsPerPlayer(), var5);
   }

   public static ClaimMap.Result transferChunk(MinecraftServer var0, UUID var1, String var2, int var3, int var4, UUID var5, String var6, String var7) {
      Objects.requireNonNull(var1, "actor");
      Objects.requireNonNull(var5, "newOwner");
      return saved(var0).transferChunk(var1, var2, var3, var4, var5, var6, LandConfig.maxClaimsPerPlayer(), var7);
   }

   public static ClaimMap.Result transferChunks(MinecraftServer var0, UUID var1, List<ClaimKey> var2, UUID var3, String var4, String var5) {
      Objects.requireNonNull(var1, "actor");
      Objects.requireNonNull(var2, "chunks");
      Objects.requireNonNull(var3, "newOwner");
      return saved(var0).transferChunks(var1, var2, var3, var4, LandConfig.maxClaimsPerPlayer(), var5);
   }

   public static ClaimMap.Result split(MinecraftServer var0, UUID var1, List<ClaimKey> var2, String var3) {
      Objects.requireNonNull(var1, "actor");
      Objects.requireNonNull(var2, "chunks");
      return saved(var0).split(var1, var2, var3);
   }

   public static ClaimMap.Result seizeParcel(MinecraftServer var0, UUID var1, UUID var2, String var3, boolean var4, String var5) {
      Objects.requireNonNull(var1, "parcel");
      Objects.requireNonNull(var2, "newOwner");
      int var6 = var4 ? LandConfig.maxClaimsPerPlayer() : 0;
      return saved(var0).seizeParcel(var1, var2, var3, var6, var5);
   }

   public static ClaimMap.Result seizeChunk(MinecraftServer var0, String var1, int var2, int var3, UUID var4, String var5, boolean var6, String var7) {
      Objects.requireNonNull(var4, "newOwner");
      int var8 = var6 ? LandConfig.maxClaimsPerPlayer() : 0;
      return saved(var0).seizeChunk(var1, var2, var3, var4, var5, var8, var7);
   }

   public static void registerGate(ClaimGate var0) {
      ClaimGates.register(var0);
   }

   public static void registerListener(LandListener var0) {
      LandEvents.register(var0);
   }

   private static ClaimSavedData saved(MinecraftServer var0) {
      return ClaimSavedData.get(Objects.requireNonNull(var0, "server"));
   }

   private static ClaimMap claims(MinecraftServer var0) {
      return saved(var0).claims();
   }

   public static final class CapturePermit {
      private final UUID actor;
      private final UUID winner;
      private final UUID expectedParcel;
      private final UUID operation;
      private final BooleanSupplier beforeOwnerChange;
      private final String winnerName;
      private final ClaimKey key;

      private CapturePermit(UUID var1, UUID var2, String var3, ClaimKey var4, UUID var5, UUID var6, BooleanSupplier beforeOwnerChange) {
         this.actor = var1;
         this.winner = var2;
         this.winnerName = var3;
         this.key = var4;
         this.expectedParcel = var5;
         this.operation = var6;
         this.beforeOwnerChange = beforeOwnerChange;
      }

      public boolean beforeOwnerChange() {
         return beforeOwnerChange.getAsBoolean();
      }

      public UUID actor() {
         return this.actor;
      }

      public UUID winner() {
         return this.winner;
      }

      public String winnerName() {
         return this.winnerName;
      }

      public ClaimKey key() {
         return this.key;
      }

      public UUID expectedParcel() {
         return this.expectedParcel;
      }

      public UUID operation() {
         return this.operation;
      }
   }

   @FunctionalInterface
   public interface OccupationBuildGuard {
      boolean deny(ServerPlayerEntity var1, ServerWorld var2, BlockPos var3);
   }

   private record OwnerIndex(int revision, String dimension, int radius, NearbyOwners.Index index) {
   }

   @FunctionalInterface
   public interface WarBreak {
      boolean allow(ServerPlayerEntity var1, ServerWorld var2, BlockPos var3, UUID var4, BlockState var5);
   }

   /** Runs before any ownership mutation; the receiver must persist its fence before returning true. */
   @FunctionalInterface
   public interface BeforeOwnerChange {
      boolean onOwnerChange(MinecraftServer server, String dimension, int chunkX, int chunkZ, UUID priorOwner, UUID winner, UUID operation);
   }

   /** Runs only after the new owner and the operation receipt are both read back from disk. */
   @FunctionalInterface
   public interface AfterOwnerChange {
      void onOwnerChange(MinecraftServer server, String dimension, int chunkX, int chunkZ, UUID priorOwner, UUID winner, UUID operation);
   }

   @FunctionalInterface
   public interface OfflineBotSaveProof {
      /** True only if all current/backup data has verified fake-only provenance. */
      boolean hasVerifiedFakeSaves(MinecraftServer server, UUID priorOwner);
   }

   @FunctionalInterface
   public interface WarCapture {
      boolean allow(ServerPlayerEntity var1, ServerWorld var2, BlockPos var3, UUID var4, UUID var5);
   }
}
