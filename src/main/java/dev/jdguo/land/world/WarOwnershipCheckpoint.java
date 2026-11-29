package dev.jdguo.land.world;

import dev.jdguo.land.claim.ClaimKey;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;

/** Reads evidence from a single atomically written claim-state image, not from a live claim cache. */
final class WarOwnershipCheckpoint {
   private WarOwnershipCheckpoint() {}

   static NbtCompound read(Path file) throws IOException {
      NbtCompound checkpoint = NbtIo.readCompressed(file.toFile());
      if (checkpoint == null || !checkpoint.contains("data", NbtElement.COMPOUND_TYPE)) {
         throw new IOException("Missing claim checkpoint data");
      }
      return checkpoint.getCompound("data");
   }

   static UUID owner(NbtCompound data, ClaimKey key) {
      NbtList claims = data.getList("Claims", NbtElement.COMPOUND_TYPE);
      UUID found = null;
      for (int i = 0; i < claims.size(); i++) {
         NbtCompound claim = claims.getCompound(i);
         if (key.dimension().equals(claim.getString("Dim"))
            && claim.contains("X", NbtElement.INT_TYPE) && claim.getInt("X") == key.chunkX()
            && claim.contains("Z", NbtElement.INT_TYPE) && claim.getInt("Z") == key.chunkZ()) {
            if (found != null || !claim.containsUuid("Owner")) return null;
            found = claim.getUuid("Owner");
         }
      }
      return found;
   }

   static String terms(UUID priorOwner, UUID winner, ClaimKey key) {
      return priorOwner + "|" + winner + "|" + key.dimension() + "|" + key.chunkX() + "," + key.chunkZ();
   }

   static boolean matches(NbtCompound data, ClaimKey key, UUID priorOwner, UUID winner, UUID operation) {
      return winner.equals(owner(data, key))
         && terms(priorOwner, winner, key).equals(data.getCompound("MarketTransfers").getString("bot-war:" + operation));
   }
}
