package dev.jdguo.land.api;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class OfflineClaimOwnerGuardTest {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    public static void main(String[] args) throws Exception {
        UUID owner = UUID.fromString("0d46fa22-33de-42c9-bf06-aa5b84d6262e");
        Path root = Files.createTempDirectory("land-offline-proof-");
        Path data = root.resolve("playerdata");
        Path current = data.resolve(owner + ".dat");
        Path previous = data.resolve(owner + ".dat_old");
        Path alias = root.resolve("other-playerdata");
        try {
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, null), "missing directory is uncertain");
            Files.writeString(data, "not a playerdata directory");
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, null), "non-directory fails closed");
            Files.delete(data);
            Files.createDirectory(data);
            AtomicInteger proofCalls = new AtomicInteger();
            check(OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner,
                () -> { proofCalls.incrementAndGet(); return false; }), "trusted directory, both names absent");
            check(proofCalls.get() == 0, "no positive provenance check necessary for absent saves");
            Files.writeString(current, "opaque current player data");
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, null), "current save blocks");
            check("opaque current player data".equals(Files.readString(current)), "data not changed");
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, () -> false), "provider rejection fails closed");
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner,
                () -> { throw new SecurityException("uncertain provider"); }), "provider exception fails closed");
            check(OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner,
                () -> { proofCalls.incrementAndGet(); return true; }), "known readable data may be separately authenticated");
            check(proofCalls.get() == 1, "positive provenance check runs for a present save");
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, () -> {
                try { Files.writeString(previous, "new data observed during proof"); }
                catch (java.io.IOException e) { throw new AssertionError(e); }
                return true;
            }), "file set changed during verification");
            Files.delete(previous);
            Files.delete(current);
            Files.writeString(previous, "opaque historical player data");
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, null), "old save blocks even when current is absent");
            check("opaque historical player data".equals(Files.readString(previous)), "backup not changed");
            Files.delete(previous);
            Files.createDirectory(previous);
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, () -> true), "unsupported backup path cannot use provider");
            Files.delete(previous);
            if (Files.getFileStore(data).supportsFileAttributeView("posix")) {
                Files.createSymbolicLink(current, root.resolve("missing"));
                check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, () -> true), "dangling file link fails closed regardless of provider");
                Files.delete(current);
                Files.createSymbolicLink(alias, data);
                check(!OfflineClaimOwnerGuard.allowsOfflineCapture(alias, owner, null), "linked directory fails closed");
                Files.delete(alias);
                var original = Files.getPosixFilePermissions(data);
                try {
                    Files.setPosixFilePermissions(data, Set.of(PosixFilePermission.OWNER_WRITE));
                    if (!Files.isReadable(data)) {
                        check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, owner, null), "inaccessible directory fails closed");
                    }
                } finally {
                    Files.setPosixFilePermissions(data, original);
                }
            }
            check(!OfflineClaimOwnerGuard.allowsOfflineCapture(data, null, null), "invalid identity fails closed");
            System.out.println("LAND_OFFLINE_PRIOR_OWNER_FILE_GUARD_PASS");
        } finally {
            Files.deleteIfExists(alias);
            Files.deleteIfExists(current);
            Files.deleteIfExists(previous);
            Files.deleteIfExists(data);
            Files.delete(root);
        }
    }
}
