package dev.jdguo.land.network;

import dev.jdguo.land.api.HouseholdAccess;
import dev.jdguo.land.claim.ClaimKey;
import dev.jdguo.land.world.ClaimSavedData;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.util.Identifier;
import java.util.UUID;

public final class FamilyPermissions {
    private FamilyPermissions() {}
    public static final Identifier CHANNEL=new Identifier("landmod","family_permissions");
    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(CHANNEL,(server,player,handler,buf,sender)->{
            final UUID request,parcel;
            final ClaimKey key;
            final int action,revision;
            try {
                request=buf.readUuid();
                key=new ClaimKey(buf.readString(256),buf.readInt(),buf.readInt());
                parcel=buf.readBoolean()?buf.readUuid():null;
                action=buf.readUnsignedByte(); // 0 status, 1 enable, 2 disable
                revision=buf.readInt();
                if(action>2 || buf.isReadable()) return;
            } catch(RuntimeException invalid) { return; }
            server.execute(()->{
                if(!RequestAccess.current(server.getPlayerManager().getPlayer(player.getUuid()),player,player.networkHandler,handler)
                        || !player.isAlive() || !ServerPlayNetworking.canSend(player,CHANNEL)) return;
                var data=ClaimSavedData.get(server);
                var map=data.claims();
                boolean ready=HouseholdAccess.ready(server);
                String status="";
                if(action==1 && !ready) status="家庭名单未接通，未开启";
                else if(action!=0) {
                    boolean saved=data.setFamilyAccess(player,key,parcel,action==1,revision);
                    status=saved?"权限已保存":"选区或归属已变，请刷新";
                }
                var response=PacketByteBufs.create();
                response.writeUuid(request);
                response.writeByte(map.familyState(player.getUuid(),key,parcel)+1);
                response.writeBoolean(ready);
                response.writeInt(map.revision());
                response.writeString(status);
                ServerPlayNetworking.send(player,CHANNEL,response);
            });
        });
    }
}
