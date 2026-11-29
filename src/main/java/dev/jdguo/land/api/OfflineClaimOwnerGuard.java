package dev.jdguo.land.api;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** A negative human-data check, or positive proof for every readable save. Neither authorizes conquest. */
final class OfflineClaimOwnerGuard {
    private OfflineClaimOwnerGuard() {}

    private record Image(Object identity, long size, FileTime created, FileTime modified) {
        Image(BasicFileAttributes a) {
            this(a.fileKey(), a.size(), a.creationTime(), a.lastModifiedTime());
        }
    }

    private record Checkpoint(Image directory, Image current, Image backup) {
        boolean absent() { return current == null && backup == null; }
    }

    static boolean allowsOfflineCapture(Path directory, UUID owner, BooleanSupplier verifiedFakeSaves) {
        if (directory == null || owner == null) return false;
        try {
            Checkpoint before = probe(directory, owner);
            if (before == null) return false;
            if (before.absent()) return true;
            return verifiedFakeSaves != null && verifiedFakeSaves.getAsBoolean()
                    && before.equals(probe(directory, owner));
        } catch (IOException | LinkageError | RuntimeException uncertain) {
            return false;
        }
    }

    private static Checkpoint probe(Path directory, UUID owner) throws IOException {
        BasicFileAttributes before = attributes(directory);
        if (!before.isDirectory()) return null;
        try (DirectoryStream<Path> ignored = Files.newDirectoryStream(directory)) {
            Image current = regularReadableImage(directory.resolve(owner + ".dat"));
            Image backup = regularReadableImage(directory.resolve(owner + ".dat_old"));
            BasicFileAttributes after = attributes(directory);
            Image observed = new Image(before);
            return after.isDirectory() && observed.equals(new Image(after))
                    ? new Checkpoint(observed, current, backup) : null;
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static Image regularReadableImage(Path path) throws IOException {
        BasicFileAttributes stats;
        try {
            stats = attributes(path);
        } catch (NoSuchFileException missing) {
            // Explicit absence; don't interpret indeterminate permissions or IO errors as absence.
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
            throw missing;
        }
        if (!stats.isRegularFile() || !Files.isReadable(path)) throw new IOException("Uncertain player save path");
        return new Image(stats);
    }
}
