package dev.jdguo.land.world;

import dev.jdguo.land.LandMod;
import dev.jdguo.land.api.LandApi;
import dev.jdguo.land.claim.Claim;
import dev.jdguo.land.claim.ClaimKey;
import dev.jdguo.land.claim.ClaimMap;
import dev.jdguo.land.claim.GovernmentOwner;
import dev.jdguo.land.claim.ParcelInfo;
import dev.jdguo.land.claim.SaleInfo;
import dev.jdguo.land.config.LandConfig;
import dev.jdguo.land.integration.MarketTradeBridge;
import dev.jdguo.land.message.LandMessages;
import dev.jdguo.land.network.ClaimSync;
import dev.jdguo.land.trade.LandTrade;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.PersistentState;
import net.minecraft.world.World;

public final class ClaimSavedData extends PersistentState {
   public static final String ID = "landmod_claims";
   private final MinecraftServer server;
   private final ClaimMap claims;
   private NbtCompound initialGrants = new NbtCompound();
   private NbtCompound marketTransfers = new NbtCompound();
   private final Set<String> unflushedGrants = new HashSet<>();

   private ClaimSavedData(MinecraftServer var1, ClaimMap var2) {
      this.server = var1;
      this.claims = var2;
   }

   public static ClaimSavedData get(MinecraftServer var0) {
      ServerWorld var1 = var0.getWorld(World.OVERWORLD);
      return var1.getPersistentStateManager().getOrCreate(var1x -> load(var0, var1x), () -> new ClaimSavedData(var0, new ClaimMap()), "landmod_claims");
   }

   private static ClaimSavedData load(MinecraftServer var0, NbtCompound var1) {
      ClaimMap var2 = ClaimMap.fromNbt(var1);
      ClaimSavedData var3 = new ClaimSavedData(var0, var2);
      var3.initialGrants = var1.getCompound("InitialGrants").copy();
      var3.marketTransfers = var1.getCompound("MarketTransfers").copy();
      if (var2.needsRewrite()) {
         var3.markDirty();
      }

      return var3;
   }

   public String initialGrantStatus(String var1) {
      if (!this.initialGrants.contains(var1)) {
         return "missing";
      } else {
         return this.unflushedGrants.contains(var1) ? "pending" : "applied";
      }
   }

   public String initialGrant(UUID var1, List<ClaimKey> var2, String var3, String var4) {
      if (var4.startsWith("government:")) {
         return "rejected:reference";
      } else if (this.initialGrants.contains(var4)) {
         if (!this.initialGrants.getString(var4).equals(var3)) {
            return "conflict";
         } else {
            return this.flushGrant(var4) ? "applied" : "pending";
         }
      } else {
         String var5 = this.server.getPlayerManager().getPlayer(var1) == null
            ? var1.toString()
            : this.server.getPlayerManager().getPlayer(var1).getGameProfile().getName();
         ClaimMap.Result var6 = this.claims.initialGrant(var2, var1, var5, LandConfig.maxClaimsPerPlayer());
         if (!var6.succeeded()) {
            return "rejected:" + var6.subject();
         } else {
            this.initialGrants.putString(var4, var3);
            this.unflushedGrants.add(var4);
            this.markDirty();
            boolean var7 = this.flushGrant(var4);
            ClaimSync.broadcast(this.server);
            LandTrade.broadcast(this.server);
            return var7 ? "applied" : "pending";
         }
      }
   }

   String allocateGovernment(ServerPlayerEntity var1, List<ClaimKey> var2, UUID var3) {
      if (this.server.isOnThread()
         && var1 != null
         && var3 != null
         && var1.hasPermissionLevel(2)
         && this.server.getPlayerManager().getPlayer(var1.getUuid()) == var1
         && var2 != null
         && !var2.isEmpty()
         && !var2.stream().anyMatch(var1x -> !var1.getWorld().getRegistryKey().getValue().toString().equals(var1x.dimension()))) {
         String var4 = "government:" + var3;
         StringBuilder var5 = new StringBuilder(var1.getUuid().toString());

         for (ClaimKey var6 : var2) {
            var5.append('|').append(var6.dimension()).append(':').append(var6.chunkX()).append(',').append(var6.chunkZ());
         }

         if (!this.initialGrants.contains(var4)) {
            ClaimMap.Result var9 = this.claims.initialGrant(var2, GovernmentOwner.ID, "服务器用地", 0);
            if (!var9.succeeded()) {
               return "rejected:" + var9.subject();
            } else {
               NbtCompound var10 = new NbtCompound();
               var10.putUuid("Operator", var1.getUuid());
               var10.putString("OperatorName", var1.getGameProfile().getName());
               var10.putLong("Time", System.currentTimeMillis());
               var10.putString("Reference", var4);
               this.claims.putParcelFlag(var9.claim().parcelId(), "government_allocation", var10);
               this.initialGrants.putString(var4, var5.toString());
               this.unflushedGrants.add(var4);
               this.markDirty();
               boolean var8 = this.flushGrant(var4);
               ClaimSync.broadcast(this.server);
               LandTrade.broadcast(this.server);
               return var8 ? "applied" : "pending";
            }
         } else if (!this.initialGrants.getString(var4).contentEquals(var5)) {
            return "conflict";
         } else {
            return this.flushGrant(var4) ? "applied" : "pending";
         }
      } else {
         return "rejected:permission";
      }
   }

   ClaimMap.Result renameGovernment(ServerPlayerEntity var1, UUID var2, String var3) {
      ParcelInfo var4 = this.claims.info(var2);
      if (var1.hasPermissionLevel(2) && var4 != null && GovernmentOwner.is(var4.owner())) {
         ClaimMap.Result var5 = this.claims.renameParcel(GovernmentOwner.ID, var2, var3);
         this.finish(var5.succeeded());
         return var5;
      } else {
         return new ClaimMap.Result(ClaimMap.Denial.NOT_OWNER, null, "");
      }
   }

   String disposeGovernment(ServerPlayerEntity var1, GovernmentLand.Disposal var2, UUID var3) {
      if (this.server.isOnThread() && var1.hasPermissionLevel(2) && this.server.getPlayerManager().getPlayer(var1.getUuid()) == var1) {
         String var4 = "government:" + var3;
         String var5 = var1.getUuid() + "|" + var2.kind() + "|" + var2.target() + "|" + var2.source() + "|" + var2.keys().size();
         if (!this.initialGrants.contains(var4)) {
            ClaimMap.Result var6 = var2.checkOrApply(this.claims, true);
            if (!var6.succeeded()) {
               return "rejected:" + var6.denial();
            } else {
               this.claims.sales();
               this.initialGrants.putString(var4, var5);
               this.unflushedGrants.add(var4);
               this.markDirty();
               boolean var7 = this.flushGrant(var4);
               ClaimSync.broadcast(this.server);
               LandTrade.broadcast(this.server);
               return var7 ? "applied" : "pending";
            }
         } else if (!this.initialGrants.getString(var4).equals(var5)) {
            return "conflict";
         } else {
            return this.flushGrant(var4) ? "applied" : "pending";
         }
      } else {
         return "rejected:permission";
      }
   }

   private boolean flushGrant(String var1) {
      Path var2 = this.server.getSavePath(WorldSavePath.ROOT).resolve("data").resolve("landmod_claims.dat");
      Path var3 = var2.resolveSibling("landmod_claims.initial.tmp");

      try {
         Files.createDirectories(var2.getParent());
         NbtCompound var4 = new NbtCompound();
         var4.put("data", this.writeNbt(new NbtCompound()));
         var4.putInt("DataVersion", SharedConstants.getGameVersion().getSaveVersion().getId());
         NbtIo.writeCompressed(var4, var3.toFile());
         try (FileChannel channel = FileChannel.open(var3, StandardOpenOption.WRITE)) {
            channel.force(true);
         }

         Files.move(var3, var2, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
         NbtCompound var17 = NbtIo.readCompressed(var2.toFile());
         if (!var17.getCompound("data").getCompound("InitialGrants").getString(var1).equals(this.initialGrants.getString(var1))) {
            return false;
         } else {
            this.unflushedGrants.clear();
            this.setDirty(false);
            return true;
         }
      } catch (RuntimeException | IOException var16) {
         this.unflushedGrants.add(var1);
         LandMod.LOGGER.error("Initial land grant awaiting durable save: {}", var1, var16);
         this.markDirty();
         return false;
      }
   }

   public String marketTransfer(UUID var1, UUID var2, String var3, UUID var4, List<ClaimKey> var5, boolean var6, String var7) {
      if (var7 != null && var7.startsWith("bot-war:")) {
         return "rejected:reference";
      } else if (var5 != null && !var5.isEmpty() && var5.size() <= 1024 && !var5.stream().anyMatch(Objects::isNull) && new HashSet(var5).size() == var5.size()) {
         List<ClaimKey> var8 = var5.stream()
            .sorted(Comparator.comparing(ClaimKey::dimension).thenComparingInt(ClaimKey::chunkX).thenComparingInt(ClaimKey::chunkZ))
            .toList();
         StringBuilder var9 = new StringBuilder(var1 + "|" + var2 + "|" + var4 + "|" + var6);

         for (ClaimKey var10 : var8) {
            var9.append('|')
               .append(var10.dimension().length())
               .append(':')
               .append(var10.dimension())
               .append(':')
               .append(var10.chunkX())
               .append(',')
               .append(var10.chunkZ());
         }

         String var16 = var9.toString();
         if (!this.marketTransfers.contains(var7)) {
            boolean var17 = var8.stream().allMatch(var3x -> {
               Claim var4x = this.claims.get(var3x.dimension(), var3x.chunkX(), var3x.chunkZ());
               return var4x != null && var1.equals(var4x.owner()) && var4.equals(var4x.parcelId());
            });
            if (!var17) {
               return "pending";
            } else {
               if (var6) {
                  ParcelInfo var12 = this.claims.info(var4);
                  if (var12 == null || !new HashSet<>(var12.chunks()).equals(new HashSet(var8))) {
                     return "rejected:SALE_STALE";
                  }
               }

               ClaimMap.Result var18;
               try {
                  int var13 = GovernmentOwner.is(var2) ? 0 : LandConfig.maxClaimsPerPlayer();
                  String var14 = GovernmentOwner.is(var2) ? "服务器用地" : var3;
                  var18 = var6
                     ? this.claims.transferParcel(var1, var4, var2, var14, var13, var7)
                     : this.claims.transferChunks(var1, var8, var2, var14, var13, var7);
               } catch (RuntimeException var15) {
                  this.markDirty();
                  return "pending";
               }

               if (!var18.succeeded()) {
                  return "rejected:" + var18.denial();
               } else {
                  this.claims.sales();
                  this.marketTransfers.putString(var7, var16);
                  this.markDirty();
                  boolean var19 = this.flushMarketTransfer(var7);
                  ClaimSync.broadcast(this.server);
                  LandTrade.broadcast(this.server);
                  return var19 ? "applied" : "pending";
               }
            }
         } else if (!var16.equals(this.marketTransfers.getString(var7))) {
            return "conflict";
         } else {
            return this.flushMarketTransfer(var7) ? "applied" : "pending";
         }
      } else {
         return "rejected:selection";
      }
   }

   private static String warTerms(UUID var0, UUID var1, ClaimKey var2) {
      return WarOwnershipCheckpoint.terms(var0, var1, var2);
   }

   public String warChunkReceipt(UUID var1, UUID var2, ClaimKey var3, UUID var4) {
      if (!this.server.isOnThread()) {
         return "pending";
      } else {
         String var5 = "bot-war:" + var4;
         if (!this.marketTransfers.contains(var5)) {
            return "missing";
         } else if (!warTerms(var1, var2, var3).equals(this.marketTransfers.getString(var5))) {
            return "conflict";
         } else {
            return this.flushMarketTransfer(var5) ? "applied" : "pending";
         }
      }
   }

   public String transferWarChunk(LandApi.CapturePermit var1) {
      if (var1 != null && this.server.isOnThread()) {
         UUID var2 = var1.actor();
         UUID var3 = var1.winner();
         ClaimKey var4 = var1.key();
         UUID var5 = var1.expectedParcel();
         UUID var6 = var1.operation();
         String var7 = this.warChunkReceipt(var2, var3, var4, var6);
         if (!var7.equals("missing")) {
            return var7;
         } else {
            String var8 = "bot-war:" + var6;
            Claim var9 = this.claims.get(var4.dimension(), var4.chunkX(), var4.chunkZ());
            if (var9 == null
               || !var2.equals(var9.owner())
               || !var5.equals(var9.parcelId())
               || GovernmentOwner.is(var2)
               || GovernmentOwner.is(var3)
               || var2.equals(var3)) {
               return "rejected:owner_or_chunk";
            } else if (this.claims.saleOf(var5) == null && var9.flags().isEmpty() && this.claims.copyParcelFlags(var5).isEmpty()) {
               ClaimMap.Result var10;
               try {
                  var10 = this.claims.transferChunks(var2, List.of(var4), var3, var1.winnerName(), LandConfig.maxClaimsPerPlayer(), var8, var1::beforeOwnerChange);
               } catch (RuntimeException var12) {
                  this.markDirty();
                  return "pending";
               }

               if (!var10.succeeded()) {
                  return "rejected:" + var10.denial();
               } else {
                  this.marketTransfers.putString(var8, warTerms(var2, var3, var4));
                  this.markDirty();
                  boolean var11 = this.flushMarketTransfer(var8);
                  ClaimSync.broadcast(this.server);
                  LandTrade.broadcast(this.server);
                  return var11 ? "applied" : "pending";
               }
            } else {
               return "rejected:locked";
            }
         }
      } else {
         return "rejected:proof";
      }
   }

   private Path checkpointFile() {
      return this.server.getSavePath(WorldSavePath.ROOT).resolve("data").resolve(ID + ".dat");
   }

   public UUID confirmedClaimOwner(ClaimKey key) {
      if (!server.isOnThread()) return null;
      Claim current = this.claims.get(key.dimension(), key.chunkX(), key.chunkZ());
      if (current == null) return null;
      try {
         UUID checkpoint = WarOwnershipCheckpoint.owner(WarOwnershipCheckpoint.read(checkpointFile()), key);
         return current.owner().equals(checkpoint) ? checkpoint : null;
      } catch (IOException | RuntimeException error) {
         return null;
      }
   }

   public boolean confirmedWarTransfer(UUID priorOwner, UUID winner, ClaimKey key, UUID operation) {
      if (!server.isOnThread()) return false;
      Claim current = this.claims.get(key.dimension(), key.chunkX(), key.chunkZ());
      if (current == null || !winner.equals(current.owner())) return false;
      try {
         return WarOwnershipCheckpoint.matches(WarOwnershipCheckpoint.read(checkpointFile()), key, priorOwner, winner, operation);
      } catch (IOException | RuntimeException error) {
         return false;
      }
   }

   private boolean flushMarketTransfer(String var1) {
      Path var2 = checkpointFile();

      try {
         DurableLandState.save(var2, this.writeNbt(new NbtCompound()), SharedConstants.getGameVersion().getSaveVersion().getId());
         this.unflushedGrants.clear();
         this.setDirty(false);
         return true;
      } catch (RuntimeException | IOException var4) {
         this.markDirty();
         LandMod.LOGGER.error("Land transfer awaiting durable save: {}", var1, var4);
         return false;
      }
   }

   public ClaimMap claims() {
      return this.claims;
   }

   public ClaimMap.Result claim(ServerPlayerEntity var1, int var2) {
      ClaimKey var3 = standing(var1);
      if (MarketTradeBridge.initialEnabled(this.server)) {
         return this.marketChunks(var1, List.of(var3), "buy");
      } else {
         boolean var4 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
         ClaimMap.Result var5 = this.claims.claim(var3.dimension(), var3.chunkX(), var3.chunkZ(), var1.getUuid(), var1.getGameProfile().getName(), var2);
         this.finish(var4 || var5.succeeded());
         return var5;
      }
   }

   public ClaimMap.Result abandon(ServerPlayerEntity var1) {
      ClaimKey var2 = standing(var1);
      boolean var3 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var4 = this.claims.abandon(var2.dimension(), var2.chunkX(), var2.chunkZ(), var1.getUuid());
      this.finish(var3 || var4.succeeded());
      return var4;
   }

   public ClaimMap.Result trust(ServerPlayerEntity var1, UUID var2, String var3) {
      ClaimKey var4 = standing(var1);
      boolean var5 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var6 = this.claims.trust(var4.dimension(), var4.chunkX(), var4.chunkZ(), var1.getUuid(), var2, var3);
      this.finish(var5 || var6.succeeded());
      return var6;
   }

   public ClaimMap.Result untrust(ServerPlayerEntity var1, UUID var2, String var3) {
      ClaimKey var4 = standing(var1);
      boolean var5 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var6 = this.claims.untrust(var4.dimension(), var4.chunkX(), var4.chunkZ(), var1.getUuid(), var2, var3);
      this.finish(var5 || var6.succeeded());
      return var6;
   }

   public ClaimMap.Result setMember(ServerPlayerEntity var1, ClaimKey var2, UUID var3, String var4, boolean var5) {
      Claim var6 = this.claims.get(var2.dimension(), var2.chunkX(), var2.chunkZ());
      if (var6 != null && GovernmentOwner.mayManage(var1.getUuid(), var6.owner(), var1.hasPermissionLevel(2))) {
         UUID var7 = var6.owner();
         ClaimMap.Result var8 = var5
            ? this.claims.trust(var2.dimension(), var2.chunkX(), var2.chunkZ(), var7, var3, var4)
            : this.claims.untrust(var2.dimension(), var2.chunkX(), var2.chunkZ(), var7, var3, var4);
         this.finish(var8.succeeded());
         return var8;
      } else {
         return new ClaimMap.Result(ClaimMap.Denial.NOT_OWNER, var6, "");
      }
   }

   public boolean setFamilyAccess(ServerPlayerEntity var1, ClaimKey var2, UUID var3, boolean var4, int var5) {
      int var6 = this.claims.revision();
      boolean var7 = this.claims.setFamilyAccess(var1.getUuid(), var2, var3, var4, var5);
      this.finish(var7 && this.claims.revision() != var6);
      return var7;
   }

   public ClaimMap.Result transfer(ServerPlayerEntity var1, UUID var2, String var3, int var4) {
      ClaimKey var5 = standing(var1);
      boolean var6 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var7 = this.claims.transfer(var5.dimension(), var5.chunkX(), var5.chunkZ(), var1.getUuid(), var2, var3, var4);
      this.finish(var6 || var7.succeeded());
      return var7;
   }

   public ClaimMap.Result claimJoin(ServerPlayerEntity var1, UUID var2, int var3) {
      ClaimKey var4 = standing(var1);
      if (MarketTradeBridge.initialEnabled(this.server)) {
         var1.sendMessage(LandMessages.chat("此服务器已启用付费初售。请先购买新区块，再合并宗地。"), false);
         return this.marketChunks(var1, List.of(var4), "buy");
      } else {
         boolean var5 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
         ClaimMap.Result var6 = this.claims
            .claimJoin(var4.dimension(), var4.chunkX(), var4.chunkZ(), var1.getUuid(), var1.getGameProfile().getName(), var3, var2);
         this.finish(var5 || var6.succeeded());
         return var6;
      }
   }

   public ClaimMap.Result renameParcel(ServerPlayerEntity var1, UUID var2, String var3) {
      boolean var4 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var5 = this.claims.renameParcel(var1.getUuid(), var2, var3);
      this.finish(var4 || var5.succeeded());
      return var5;
   }

   public ClaimMap.Result merge(ServerPlayerEntity var1, UUID var2, UUID var3) {
      boolean var4 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var5 = this.claims.merge(var1.getUuid(), var2, var3);
      this.finish(var4 || var5.succeeded());
      return var5;
   }

   public ClaimMap.Result split(ServerPlayerEntity var1, List<ClaimKey> var2, String var3) {
      boolean var4 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var5 = this.claims.split(var1.getUuid(), var2, var3);
      this.finish(var4 || var5.succeeded());
      return var5;
   }

   public ClaimMap.Result split(UUID var1, List<ClaimKey> var2, String var3) {
      ClaimMap.Result var4 = this.claims.split(var1, var2, var3);
      this.finish(var4.succeeded());
      return var4;
   }

   public ClaimMap.Result transferChunks(ServerPlayerEntity var1, List<ClaimKey> var2, UUID var3, String var4, int var5) {
      boolean var6 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var7 = this.claims.transferChunks(var1.getUuid(), var2, var3, var4, var5, "");
      this.finish(var6 || var7.succeeded());
      return var7;
   }

   public ClaimMap.Result transferChunks(UUID var1, List<ClaimKey> var2, UUID var3, String var4, int var5, String var6) {
      ClaimMap.Result var7 = this.claims.transferChunks(var1, var2, var3, var4, var5, var6);
      this.finish(var7.succeeded());
      return var7;
   }

   public ClaimMap.Result transferChunk(UUID var1, String var2, int var3, int var4, UUID var5, String var6, int var7, String var8) {
      ClaimMap.Result var9 = this.claims.transfer(var2, var3, var4, var1, var5, var6, var7, var8);
      this.finish(var9.succeeded());
      return var9;
   }

   public ClaimMap.Result transferParcel(UUID var1, UUID var2, UUID var3, String var4, int var5, String var6) {
      ClaimMap.Result var7 = this.claims.transferParcel(var1, var2, var3, var4, var5, var6);
      this.finish(var7.succeeded());
      return var7;
   }

   public ClaimMap.Result seizeParcel(UUID var1, UUID var2, String var3, int var4, String var5) {
      ClaimMap.Result var6 = this.claims.seizeParcel(var1, var2, var3, var4, var5);
      this.finish(var6.succeeded());
      return var6;
   }

   public ClaimMap.Result seizeChunk(String var1, int var2, int var3, UUID var4, String var5, int var6, String var7) {
      ClaimMap.Result var8 = this.claims.seizeChunk(var1, var2, var3, var4, var5, var6, var7);
      this.finish(var8.succeeded());
      return var8;
   }

   public boolean putParcelFlag(UUID var1, String var2, NbtElement var3) {
      boolean var4 = this.claims.putParcelFlag(var1, var2, var3);
      this.finish(var4);
      return var4;
   }

   public ClaimMap.Result sellParcel(ServerPlayerEntity var1, UUID var2) {
      return this.market(var1, var2, "sell", List.of());
   }

   public ClaimMap.Result sellChunks(ServerPlayerEntity var1, List<ClaimKey> var2) {
      return this.marketChunks(var1, var2, "sell");
   }

   public ClaimMap.Result cancelSale(ServerPlayerEntity var1, UUID var2) {
      return this.market(var1, var2, "cancel", List.of());
   }

   public ClaimMap.Result buyParcel(ServerPlayerEntity var1, UUID var2) {
      return this.market(var1, var2, "buy", List.of());
   }

   public ClaimMap.Result buyChunks(ServerPlayerEntity var1, List<ClaimKey> var2) {
      return this.marketChunks(var1, var2, "buy");
   }

   public ClaimMap.Result buyStanding(ServerPlayerEntity var1) {
      return this.marketChunks(var1, List.of(standing(var1)), "buy");
   }

   private ClaimMap.Result marketChunks(ServerPlayerEntity var1, List<ClaimKey> var2, String var3) {
      if (var2 != null && !var2.isEmpty()) {
         Claim var4 = this.claims.get(((ClaimKey)var2.get(0)).dimension(), ((ClaimKey)var2.get(0)).chunkX(), ((ClaimKey)var2.get(0)).chunkZ());
         if (var4 == null && var3.equals("buy") && var2.stream().allMatch(var1x -> this.claims.get(var1x.dimension(), var1x.chunkX(), var1x.chunkZ()) == null)) {
            return this.market(var1, null, "buy", var2);
         } else if (var4 == null) {
            var1.sendMessage(LandMessages.chat(var3.equals("sell") ? "选中的是无主地块，不能出售。请先购买取得所有权，再选择自己的领地出售。" : "选区混合了无主地块与已有领地，请分别选择购买。"), false);
            return new ClaimMap.Result(ClaimMap.Denial.NOT_CLAIMED, null, "");
         } else {
            for (ClaimKey var5 : var2) {
               Claim var7 = this.claims.get(var5.dimension(), var5.chunkX(), var5.chunkZ());
               if (var7 == null || !var7.parcelId().equals(var4.parcelId())) {
                  var1.sendMessage(LandMessages.chat("请只选择同一宗地内的区块；不同宗地需分别交易。"), false);
                  return new ClaimMap.Result(ClaimMap.Denial.MIXED_PARCEL, null, "");
               }
            }

            return this.market(var1, var4.parcelId(), var3, var2);
         }
      } else {
         var1.sendMessage(LandMessages.chat("还没有选中区块。"), false);
         return new ClaimMap.Result(ClaimMap.Denial.NOT_CLAIMED, null, "");
      }
   }

   private ClaimMap.Result market(ServerPlayerEntity var1, UUID var2, String var3, List<ClaimKey> var4) {
      MarketTradeBridge.open(var1, var2, var3, var4);
      return new ClaimMap.Result(ClaimMap.Denial.GATE, null, "market_confirmation");
   }

   private SaleInfo saleOfKey(ClaimKey var1) {
      Claim var2 = this.claims.get(var1.dimension(), var1.chunkX(), var1.chunkZ());
      return var2 == null ? null : this.claims.saleOf(var2.parcelId());
   }

   private ClaimMap.Result tracked(ServerPlayerEntity var1, Supplier<ClaimMap.Result> var2, Consumer<ClaimMap.Result> var3) {
      int var4 = this.claims.revision();
      int var5 = this.claims.saleRevision();
      this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      ClaimMap.Result var6 = (ClaimMap.Result)var2.get();
      this.claims.sales();
      if (this.claims.revision() != var4) {
         this.markDirty();
         ClaimSync.broadcast(this.server);
      }

      if (this.claims.saleRevision() != var5) {
         this.markDirty();
         LandTrade.broadcast(this.server);
      }

      var3.accept(var6);
      return var6;
   }

   public void touch(ServerPlayerEntity var1) {
      boolean var2 = this.claims.updateName(var1.getUuid(), var1.getGameProfile().getName());
      this.finish(var2);
   }

   public void putFlag(Claim var1, String var2, NbtElement var3) {
      var1.putFlag(var2, var3);
      this.finish(true);
   }

   private void finish(boolean var1) {
      if (var1) {
         this.claims.sales();
         this.markDirty();
         ClaimSync.broadcast(this.server);
         LandTrade.broadcast(this.server);
      }
   }

   public static ClaimKey standing(ServerPlayerEntity var0) {
      BlockPos var1 = var0.getBlockPos();
      String var2 = var0.getWorld().getRegistryKey().getValue().toString();
      return new ClaimKey(var2, var1.getX() >> 4, var1.getZ() >> 4);
   }

   @Override
   public NbtCompound writeNbt(NbtCompound nbt) {
      NbtCompound var2 = this.claims.toNbt();

      for (String var3 : var2.getKeys()) {
         NbtElement var5 = var2.get(var3);
         if (var5 != null) {
            nbt.put(var3, var5.copy());
         }
      }

      nbt.put("InitialGrants", this.initialGrants.copy());
      nbt.put("MarketTransfers", this.marketTransfers.copy());
      return nbt;
   }
}
