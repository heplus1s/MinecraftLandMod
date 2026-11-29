package dev.jdguo.land.world;

import dev.jdguo.land.claim.ClaimKey;
import dev.jdguo.land.claim.ClaimMap;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.nbt.NbtCompound;

public final class WarOwnerChangeTest {
    private static final String DIM = "minecraft:overworld";
    private static final UUID OLD = UUID.fromString("269cc068-64e1-4987-a82e-427ffc09a03a");
    private static final UUID WINNER = UUID.fromString("0d46fa22-33de-42c9-bf06-aa5b84d6262e");
    private static final UUID OP = UUID.fromString("9991c963-4d80-407f-824d-6b55def072c9");
    private static final ClaimKey TARGET = new ClaimKey(DIM, -13, 21);
    private static final ClaimKey ADJACENT = new ClaimKey(DIM, -13, 22);

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("land-war-checkpoint-");
        Path disk = dir.resolve("landmod_claims.dat");
        try {
            checkBreakout(false, disk); // Entire parcel.
            checkBreakout(true, disk); // One chunk split from a larger parcel.
            System.out.println("LAND_WAR_BEFORE_GATE_AND_CHECKPOINT_PASS");
        } finally {
            Files.deleteIfExists(disk);
            Files.deleteIfExists(dir.resolve("landmod_claims.dat.transfer.tmp"));
            Files.deleteIfExists(dir);
        }
    }

    private static void checkBreakout(boolean multiChunk, Path disk) throws IOException {
        ClaimMap claims = new ClaimMap();
        var parcel = claims.claim(DIM, TARGET.chunkX(), TARGET.chunkZ(), OLD, "test owner", 32);
        check(parcel.succeeded(), "test claim");
        if (multiChunk) check(claims.claimJoin(DIM, ADJACENT.chunkX(), ADJACENT.chunkZ(), OLD, "test owner", 32, parcel.claim().parcelId()).succeeded(), "neighbor belongs to prior owner");
        DurableLandState.save(disk, claims.toNbt(), 3465);
        AtomicInteger hookCalls = new AtomicInteger();
        var denied = claims.transferChunks(OLD, List.of(TARGET), WINNER, "test winner", 32, "bot-war:" + OP, () -> {
            hookCalls.incrementAndGet();
            check(OLD.equals(claims.get(DIM, TARGET.chunkX(), TARGET.chunkZ()).owner()), "before sees prior owner");
            return false;
        });
        check(!denied.succeeded() && hookCalls.get() == 1, "before denial is honored");
        check(OLD.equals(claims.get(DIM, TARGET.chunkX(), TARGET.chunkZ()).owner()), "denial leaves claim unchanged");

        var result = claims.transferChunks(OLD, List.of(TARGET), WINNER, "test winner", 32, "bot-war:" + OP, () -> {
            hookCalls.incrementAndGet();
            check(OLD.equals(claims.get(DIM, TARGET.chunkX(), TARGET.chunkZ()).owner()), "before still sees prior owner");
            return true;
        });
        check(result.succeeded() && hookCalls.get() == 2, "before approval changes owner once");
        check(!WarOwnershipCheckpoint.matches(WarOwnershipCheckpoint.read(disk), TARGET, OLD, WINNER, OP), "RAM transfer cannot trigger durable cleanup");
        if (multiChunk) check(OLD.equals(claims.get(DIM, ADJACENT.chunkX(), ADJACENT.chunkZ()).owner()), "neighbor not transferred");
        NbtCompound correct = claims.toNbt();
        DurableLandState.save(disk, correct, 3465);
        check(!WarOwnershipCheckpoint.matches(WarOwnershipCheckpoint.read(disk), TARGET, OLD, WINNER, OP), "owner without receipt is not a confirmation");
        NbtCompound receipts = new NbtCompound();
        receipts.putString("bot-war:" + OP, WarOwnershipCheckpoint.terms(OLD, WINNER, TARGET));
        correct.put("MarketTransfers", receipts);
        DurableLandState.save(disk, correct, 3465);
        NbtCompound actual = WarOwnershipCheckpoint.read(disk);
        check(WarOwnershipCheckpoint.matches(actual, TARGET, OLD, WINNER, OP), "exact saved receipt and owner confirmed");
        check(!WarOwnershipCheckpoint.matches(actual, ADJACENT, OLD, WINNER, OP), "receipt cannot be replayed against another chunk");
        check(!WarOwnershipCheckpoint.matches(actual, TARGET, WINNER, OLD, OP), "receipt cannot be replayed with switched holder");
        check(!WarOwnershipCheckpoint.matches(actual, TARGET, OLD, WINNER, OLD), "receipt cannot be replayed with another operation");

        check(claims.transfer(DIM, TARGET.chunkX(), TARGET.chunkZ(), WINNER, OLD, "former owner", 32).succeeded(), "normal Land transfer still works");
        NbtCompound newer = claims.toNbt();
        newer.put("MarketTransfers", receipts.copy());
        DurableLandState.save(disk, newer, 3465);
        check(!WarOwnershipCheckpoint.matches(WarOwnershipCheckpoint.read(disk), TARGET, OLD, WINNER, OP), "historic receipt cannot confirm a superseded claim");
    }
}
