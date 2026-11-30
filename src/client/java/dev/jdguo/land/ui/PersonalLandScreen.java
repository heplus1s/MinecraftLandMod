package dev.jdguo.land.ui;

import dev.jdguo.land.client.ClientClaims;
import dev.jdguo.land.client.ClaimDisplayPreferences;
import dev.jdguo.land.claim.ClaimKey;
import dev.jdguo.land.network.FamilyPermissions;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Player tools only. Rename/member operations still enforce ownership on the server. */
public final class PersonalLandScreen extends Screen {
    private final Screen parent;
    private ButtonWidget rename, permissions, display, family;
    private record Scope(ClaimKey anchor, UUID parcel) {}
    private Scope familyScope;
    private UUID familyRequest;
    private int familyState=-1,familyRevision,wait;
    private boolean familyReady;
    private String familyStatus="";
    public static void registerFamily() {
        ClientPlayNetworking.registerGlobalReceiver(FamilyPermissions.CHANNEL,(client,handler,buf,sender)->{
            final UUID request;
            final int state,revision;
            final boolean ready;
            final String notice;
            try {
                request=buf.readUuid(); state=buf.readUnsignedByte()-1; ready=buf.readBoolean();
                revision=buf.readInt(); notice=buf.readString(160);
                if(state < -1 || state > 2 || buf.isReadable()) return;
            } catch(RuntimeException malformed) { return; }
            client.execute(()->{
                if(client.getNetworkHandler()!=handler || !(client.currentScreen instanceof PersonalLandScreen screen)
                        || !request.equals(screen.familyRequest) || client.world!=screen.world) return;
                screen.familyRequest=null; screen.familyState=state; screen.familyRevision=revision;
                screen.familyReady=ready; screen.familyStatus=notice; screen.update();
            });
        });
    }
    private Object connection, world;
    public PersonalLandScreen(Screen parent){super(Text.literal("我的领地"));this.parent=parent;}
    @Override protected void init(){
        connection=client.getNetworkHandler();world=client.world;
        int w=Math.min(280,width-24),x=(width-w)/2,half=(w-6)/2;
        rename=addDrawableChild(ButtonWidget.builder(Text.literal("宗地命名"),b->client.setScreen(new ParcelNameScreen(this))).dimensions(x,56,half,20).build());
        permissions=addDrawableChild(ButtonWidget.builder(Text.literal("区块成员权限"),b->client.setScreen(new ClaimPermissionsScreen(this))).dimensions(x+half+6,56,half,20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("我的颜色"),b->client.setScreen(new OwnerColorScreen(this))).dimensions(x,84,half,20).build());
        display=addDrawableChild(ButtonWidget.builder(Text.literal("隐藏领地"),b->ClaimDisplayPreferences.toggle()).dimensions(x+half+6,84,half,20).build());
        family=addDrawableChild(ButtonWidget.builder(Text.literal("家庭成员权限"),b->sendFamily(familyState==1 || familyState==2 && !familyReady?2:1))
                .dimensions(x,112,w,20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("返回"),b->close()).dimensions(x,height-26,w,20).build());update();
    }
    private boolean ownsSelection(){
        if(client.player==null||LandPick.selected().isEmpty())return false;
        return LandPick.selected().stream().allMatch(k->{var e=ClientClaims.get(k.dimension(),k.chunkX(),k.chunkZ());return e!=null&&client.player.getUuid().equals(e.owner());});
    }
    private Scope selectedFamilyScope() {
        var selected=LandPick.selected();
        if(!ownsSelection()) return null;
        var first=selected.get(0);
        if(LandPick.mode()==LandPick.Mode.CHUNK) return selected.size()==1?new Scope(first,null):null;
        var entry=ClientClaims.get(first.dimension(),first.chunkX(),first.chunkZ());
        if(entry==null || ClientClaims.parcelChunks(first.dimension(),entry.parcelId())!=selected.size()) return null;
        if(!selected.stream().allMatch(k->{
            var row=ClientClaims.get(k.dimension(),k.chunkX(),k.chunkZ());
            return row!=null && k.dimension().equals(first.dimension()) && row.parcelId().equals(entry.parcelId());
        })) return null;
        return new Scope(first,entry.parcelId());
    }
    private void sendFamily(int operation) {
        if(familyScope==null || familyRequest!=null || !ClientPlayNetworking.canSend(FamilyPermissions.CHANNEL)) return;
        familyRequest=UUID.randomUUID(); wait=0;
        var buffer=PacketByteBufs.create();
        buffer.writeUuid(familyRequest);
        buffer.writeString(familyScope.anchor().dimension(),256);
        buffer.writeInt(familyScope.anchor().chunkX()); buffer.writeInt(familyScope.anchor().chunkZ());
        buffer.writeBoolean(familyScope.parcel()!=null);
        if(familyScope.parcel()!=null) buffer.writeUuid(familyScope.parcel());
        buffer.writeByte(operation); buffer.writeInt(familyRevision);
        ClientPlayNetworking.send(FamilyPermissions.CHANNEL,buffer);
    }
    private void update(){
        boolean own=ownsSelection();permissions.active=own&&LandPick.selected().size()==1;
        rename.active=own&&LandPick.selected().stream().map(k->ClientClaims.get(k.dimension(),k.chunkX(),k.chunkZ()).parcelId()).distinct().count()==1;
        var selected=selectedFamilyScope();
        if(!java.util.Objects.equals(familyScope,selected)) {
            familyScope=selected; familyRequest=null; familyReady=false; familyState=-1; familyStatus="";
            sendFamily(0);
        }
        family.active=familyScope!=null && familyRequest==null && familyState>=0
                && (familyReady || familyState==1 || familyState==2);
        family.setMessage(Text.literal("家庭成员权限：" + (familyRequest!=null?"查询中":
                familyScope==null?"请选择一个区块或宗地":familyState==1?"已开启，点击关闭":
                familyState==2?(familyReady?"部分开启，点击全部开启":"部分开启，点击全部关闭"):
                !familyReady?"家庭名单不可用":"已关闭，点击开启")));
        display.setMessage(Text.literal(ClaimDisplayPreferences.visible()?"本机隐藏领地":"本机显示领地"));
    }
    @Override public void tick(){
        if(client.getNetworkHandler()!=connection||client.world!=world){close();return;}
        if(familyRequest!=null && ++wait>=160) { familyRequest=null; familyState=-1; familyStatus="未收到确认，返回重新打开"; }
        update();
    }
    @Override public boolean shouldPause(){return false;}
    @Override public void close(){client.setScreen(parent);}
    @Override public void render(DrawContext ctx,int mx,int my,float delta){
        renderBackground(ctx);
        int cardWidth = Math.min(280,width-24);
        LandPanel.frame(ctx, (width-cardWidth)/2-8, 4, cardWidth+16, height-3);int w=Math.min(280,width-24),x=(width-w)/2;
        ctx.drawTextWithShadow(textRenderer,title,x,12,0xFFFFFF);
        String status=ownsSelection()?"当前选中自己的 "+LandPick.selected().size()+" 个区块":"请先在地图选中自己的领地";
        ctx.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(status,w),x,34,0xDDDDDD);
        var lines=textRenderer.wrapLines(Text.literal(familyStatus.isEmpty()?"家庭成员使用原有的建设、挖矿和容器权限。":familyStatus),w);
        int max=Math.max(0,(height-166)/10);for(int i=0;i<Math.min(max,lines.size());i++)ctx.drawTextWithShadow(textRenderer,lines.get(i),x,140+i*10,0xBBBBBB);
        super.render(ctx,mx,my,delta);
    }
}
