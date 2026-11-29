package dev.jdguo.land.api;

import net.minecraft.server.MinecraftServer;
import java.util.Objects;
import java.util.UUID;

/** Trusted server addon bridge; a missing or failing authoritative roster never permits access. */
public final class HouseholdAccess {
    private HouseholdAccess() {}
    public interface Directory {
        boolean ready(MinecraftServer server);
        boolean member(MinecraftServer server,UUID owner,UUID member);
    }
    private static volatile Directory directory;
    public static synchronized void register(Directory provider) {
        if(directory!=null) throw new IllegalStateException("household directory already installed");
        directory=Objects.requireNonNull(provider);
    }
    public static boolean ready(MinecraftServer server) {
        try { if(server==null || !server.isOnThread()) return false;
            var provider=directory;
            if(provider!=null) return provider.ready(server);
            return Bridge.READY!=null && Boolean.TRUE.equals(Bridge.READY.invoke(null,server)); }
        catch(ReflectiveOperationException | RuntimeException | LinkageError invalid) { return false; }
    }
    public static boolean member(MinecraftServer server,UUID owner,UUID member) {
        if(!ready(server)) return false;
        try {
            var provider=directory;
            if(provider!=null) return provider.member(server,owner,member);
            return Bridge.MEMBER!=null && Boolean.TRUE.equals(Bridge.MEMBER.invoke(null,server,owner,member));
        }
        catch(ReflectiveOperationException | RuntimeException | LinkageError invalid) { return false; }
    }
    private static final class Bridge {
        static final java.lang.reflect.Method READY=method("ready",MinecraftServer.class);
        static final java.lang.reflect.Method MEMBER=method("isMember",MinecraftServer.class,UUID.class,UUID.class);
        private static java.lang.reflect.Method method(String name,Class<?>... arguments) {
            if(!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("societybots")) return null;
            try { return Class.forName("dev.societybots.fabric.FamilyRosterAccess").getMethod(name,arguments); }
            catch(ReflectiveOperationException | LinkageError | RuntimeException unavailable) { return null; }
        }
    }
}
