package dev.jdguo.land.claim;

import java.util.*;
import java.util.function.Predicate;
import net.minecraft.nbt.*;
import net.minecraft.util.math.BlockPos;

/** Placement-only contract leases. Callers are confined to the server thread. */
public final class ConstructionPermits {
    public record Permit(String contractId, UUID owner, UUID contractor, String dimension,
                         BlockPos min, BlockPos max, long expiresAtTick, String reference) {
        public boolean contains(String dim, BlockPos p) {
            return dimension.equals(dim) && p.getX() >= min.getX() && p.getX() <= max.getX()
                && p.getY() >= min.getY() && p.getY() <= max.getY()
                && p.getZ() >= min.getZ() && p.getZ() <= max.getZ();
        }
    }
    private final Map<String, Permit> active = new HashMap<>();
    private final Map<String, String> ended = new HashMap<>();
    public boolean grant(ClaimMap claims, Permit p, long now, Predicate<Permit> valid) {
        if (p == null || p.contractId() == null || p.contractId().isBlank() || p.contractId().length()>160
            || p.owner()==null || p.contractor()==null || GovernmentOwner.is(p.owner())
            || GovernmentOwner.is(p.contractor()) || p.owner().equals(p.contractor())
            || p.dimension()==null || p.dimension().isBlank() || p.min()==null || p.max()==null
            || p.reference()==null || p.reference().isBlank() || p.reference().length()>160
            || p.min().getX()>p.max().getX() || p.min().getY()>p.max().getY() || p.min().getZ()>p.max().getZ()
            || p.min().getX() < -30000000 || p.max().getX() > 30000000
            || p.min().getZ() < -30000000 || p.max().getZ() > 30000000
            || p.min().getY() < -2048 || p.max().getY() > 2047
            || p.expiresAtTick()<=now || active.containsKey(p.contractId()) || ended.containsKey(p.contractId())
            || !ownsBox(claims,p)) return false;
        int revision=claims.revision();
        if(!valid(valid,p) || revision!=claims.revision() || !ownsBox(claims,p)) return false;
        active.put(p.contractId(),new Permit(p.contractId(),p.owner(),p.contractor(),p.dimension(),
            p.min().toImmutable(),p.max().toImmutable(),p.expiresAtTick(),p.reference()));
        return true;
    }
    private static boolean valid(Predicate<Permit> authority, Permit permit) {
        try { return authority!=null && authority.test(permit); }
        catch(RuntimeException | LinkageError failure) { return false; }
    }
    private boolean ownsBox(ClaimMap claims, Permit p) {
        long width=((long)p.max().getX()>>4)-(p.min().getX()>>4)+1;
        long depth=((long)p.max().getZ()>>4)-(p.min().getZ()>>4)+1;
        if(width<=0 || depth<=0 || width*depth>1024) return false;
        for(int x=p.min().getX()>>4; x<=(p.max().getX()>>4); x++)
            for(int z=p.min().getZ()>>4; z<=(p.max().getZ()>>4); z++) {
                Claim c=claims.get(p.dimension(),x,z);
                if(c==null || !p.owner().equals(c.owner())) return false;
            }
        return true;
    }
    public boolean revoke(String id,String reason) {
        if(active.remove(id)==null) return false;
        ended.put(id,reason==null || reason.isBlank() ? "revoked" : reason); return true;
    }
    public void ownerChanging(Claim c) {
        for(Permit p:List.copyOf(active.values()))
            if(p.dimension().equals(c.dimension()) && c.chunkX()>=(p.min().getX()>>4)
                && c.chunkX()<=(p.max().getX()>>4) && c.chunkZ()>=(p.min().getZ()>>4)
                && c.chunkZ()<=(p.max().getZ()>>4)) revoke(p.contractId(),"ownership_change");
    }
    public String status(ClaimMap claims,String id,long now,Predicate<Permit> valid) {
        Permit p=active.get(id);
        if(p!=null) {
            if(now>=p.expiresAtTick()) revoke(id,"timeout");
            else if(!ownsBox(claims,p)) revoke(id,"ownership_change");
            else if(!valid(valid,p)) revoke(id,"contract_inactive");
        }
        return active.containsKey(id) ? "active" : ended.getOrDefault(id,"missing");
    }
    public boolean allowsPlacement(ClaimMap claims,UUID actor,String dim,BlockPos pos,boolean replaceable,
                                   long now,Predicate<Permit> valid) {
        if(!replaceable || actor==null) return false;
        for(Permit p:List.copyOf(active.values()))
            if(p.contractor().equals(actor) && p.contains(dim,pos)
                && status(claims,p.contractId(),now,valid).equals("active")) return true;
        return false;
    }
    public boolean refresh(ClaimMap claims,long now,Predicate<Permit> valid) {
        int before=active.size();
        for(String id:List.copyOf(active.keySet())) status(claims,id,now,valid);
        return before!=active.size();
    }
    public NbtCompound toNbt() {
        NbtCompound out=new NbtCompound(), done=new NbtCompound(); NbtList list=new NbtList();
        for(Permit p:active.values()) {
            NbtCompound n=new NbtCompound();
            n.putString("Id",p.contractId()); n.putUuid("Owner",p.owner()); n.putUuid("Bot",p.contractor());
            n.putString("Dim",p.dimension()); n.putLong("Min",p.min().asLong()); n.putLong("Max",p.max().asLong());
            n.putLong("Expiry",p.expiresAtTick()); n.putString("Reference",p.reference()); list.add(n);
        }
        ended.forEach(done::putString); out.put("Active",list); out.put("Ended",done); return out;
    }
    public void read(NbtCompound n) {
        NbtCompound done=n.getCompound("Ended"); for(String k:done.getKeys()) ended.put(k,done.getString(k));
        NbtList list=n.getList("Active",NbtElement.COMPOUND_TYPE);
        for(int i=0;i<list.size();i++) {
            NbtCompound p=list.getCompound(i);
            if(p.containsUuid("Owner") && p.containsUuid("Bot") && !ended.containsKey(p.getString("Id")))
                active.put(p.getString("Id"),new Permit(p.getString("Id"),p.getUuid("Owner"),p.getUuid("Bot"),
                    p.getString("Dim"),BlockPos.fromLong(p.getLong("Min")),BlockPos.fromLong(p.getLong("Max")),
                    p.getLong("Expiry"),p.getString("Reference")));
        }
    }
}
