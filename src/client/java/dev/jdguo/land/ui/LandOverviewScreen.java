package dev.jdguo.land.ui;

import dev.jdguo.land.claim.ClaimKey;
import dev.jdguo.land.claim.GovernmentOwner;
import dev.jdguo.land.client.ClientClaims;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

public final class LandOverviewScreen extends Screen {
    private static final int ROW = LandOverviewLayout.ROW;
    private final Screen parent;
    private Object world, connection;
    private ClaimKey standing;
    private int generation, offset, panelX, panelWidth;
    private boolean ownedTab, initialized, synced;
    private LandOverviewLayout geometry;
    private List<Line> displayed = List.of();
    private record Line(String label, String details, ClaimKey key) {}

    public LandOverviewScreen(Screen parent) { super(Text.literal("领地看板")); this.parent = parent; }

    @Override protected void init() {
        if (!initialized) {
            world = client.world;
            connection = client.getNetworkHandler();
            initialized = true;
        }
        rebuild();
    }

    private ClaimKey position() {
        String dim = ClientWorldContext.currentDimension(client);
        return client.player == null || dim == null ? null
                : new ClaimKey(dim, client.player.getBlockX() >> 4, client.player.getBlockZ() >> 4);
    }

    private boolean sameWorld() { return world == client.world && connection == client.getNetworkHandler(); }
    @Override public boolean shouldPause() { return false; }
    @Override public void close() { client.setScreen(parent); }

    @Override public void tick() {
        if (!sameWorld()) { client.setScreen(null); return; }
        if (!Objects.equals(standing, position()) || generation != ClientClaims.generation() || synced != ClientClaims.synchronizedSnapshot()) rebuild();
    }

    private ClientClaims.Entry entry(ClaimKey key) {
        return key == null ? null : ClientClaims.get(key.dimension(), key.chunkX(), key.chunkZ());
    }

    private boolean own(ClientClaims.Entry entry) {
        return entry != null && client.player != null && client.player.getUuid().equals(entry.owner());
    }

    private static String coords(ClaimKey key) { return key.chunkX() + ", " + key.chunkZ(); }

    private String status(ClaimKey key) {
        if (key == null || !synced) return "等待领地同步";
        var entry = entry(key);
        if (entry == null) return "未登记领主";
        if (own(entry)) return "我拥有";
        if (GovernmentOwner.is(entry.owner())) return "服务器用地";
        return "已占有：" + entry.ownerName();
    }

    private List<Line> rows() {
        var out = new ArrayList<Line>();
        if (standing == null || !synced) return out;
        if (ownedTab) {
            var groups = new LinkedHashMap<UUID,List<ClientClaims.Entry>>();
            for (var entry : ClientClaims.owned(standing.dimension(), client.player.getUuid()))
                groups.computeIfAbsent(entry.parcelId(), unused -> new ArrayList<>()).add(entry);
            for (var group : groups.values()) {
                var entry = group.get(0);
                var key = new ClaimKey(standing.dimension(), entry.chunkX(), entry.chunkZ());
                String name = entry.name().isBlank() ? "未命名宗地" : entry.name();
                out.add(new Line(name + " · " + group.size() + " 区块", name + "，定位 " + coords(key), key));
            }
        } else {
            int[][] directions = {{0,-1},{1,0},{0,1},{-1,0}};
            String[] labels = {"北", "东", "南", "西"};
            for (int i = 0; i < directions.length; i++) {
                var key = new ClaimKey(standing.dimension(), standing.chunkX()+directions[i][0], standing.chunkZ()+directions[i][1]);
                String label = labels[i] + " · " + coords(key) + " · " + status(key);
                var entry = entry(key);
                out.add(new Line(label, entry == null || entry.name().isBlank() ? label : label + " · " + entry.name(), key));
            }
        }
        return out;
    }

    private int visibleRows() { return geometry.visibleRows(); }

    private ButtonWidget action(String label, String help, int x, int y, int w, Runnable pressed) {
        String shown = textRenderer.trimToWidth(label, Math.max(1,w-9));
        return addDrawableChild(ButtonWidget.builder(Text.literal(shown), b -> pressed.run())
                .dimensions(x,y,w,20).tooltip(Tooltip.of(Text.literal(help))).build());
    }

    private void webGrid(ClaimKey key) { client.setScreen(new LandBoardScreen(this,key)); }

    private void rebuild() {
        clearChildren();
        standing = position();
        generation = ClientClaims.generation();
        synced = ClientClaims.synchronizedSnapshot();
        geometry = LandOverviewLayout.fit(width,height);
        panelWidth = geometry.width();
        panelX = geometry.x();
        int x = panelX+8, across = panelWidth-16, half = (across-4)/2, third = (across-8)/3;
        action("邻近区块","四个相邻区块的归属，点击定位到网格",x,67,half,()->tab(false)).active = ownedTab;
        action("我的领地","当前维度内属于你的宗地；滚轮可翻阅",x+half+4,67,across-half-4,()->tab(true)).active = !ownedTab;
        var list = displayed = rows();
        offset = Math.max(0,Math.min(offset,Math.max(0,list.size()-visibleRows())));
        for (int i=0; i<visibleRows() && offset+i<list.size(); i++) {
            Line row = list.get(offset+i);
            action(row.label(),row.details(),x,geometry.listTop()+i*ROW,across,()->webGrid(row.key()));
        }
        var current = standing;
        var land = entry(current);
        if (land == null) {
            action("占领","用服务器原有 /land claim 申请占领脚下区块",x,geometry.firstAction(),third,()->confirm(current,"占领","land claim",false)).active = current != null && synced;
        } else {
            action("释放","仅能释放自己脚下的区块，执行前再次确认",x,geometry.firstAction(),third,()->confirm(current,"释放","land abandon",true)).active = own(land);
        }
        action("购买","选择脚下区块，再进入已有市场报价及确认流程",x+third+4,geometry.firstAction(),third,
                ()-> buy(current)).active = current != null && synced && !own(land) &&
                (land == null || ClientSales.forSale(current.dimension(), current.chunkX(), current.chunkZ()));
        action("权限","打开脚下自有区块的成员、家庭权限和本机领地显示设置",x+2*(third+4),geometry.firstAction(),across-2*(third+4),
                ()->{ select(current); client.setScreen(new PersonalLandScreen(this)); }).active = own(land);
        action("地图网格","进入原有区块／宗地选取与市场工具",x,geometry.secondAction(),third,()->webGrid(current));
        action(LandQuotes.canManage()?"管理员":"我的配色",LandQuotes.canManage()?"打开原有领地管理工具":"更换你的领地配色",
                x+third+4,geometry.secondAction(),third,()->client.setScreen(LandQuotes.canManage()?new LandManageScreen(this):new OwnerColorScreen(this)));
        action("返回","关闭看板",x+2*(third+4),geometry.secondAction(),across-2*(third+4),this::close);
    }

    private void tab(boolean owned) { ownedTab=owned; offset=0; rebuild(); }

    private void select(ClaimKey key) {
        LandPick.clear();
        if (LandPick.mode() != LandPick.Mode.CHUNK) LandPick.toggleMode();
        LandPick.click(key.dimension(),key.chunkX(),key.chunkZ());
        if (ClientWorldContext.supported()) LandPick.requireContext();
    }

    private void buy(ClaimKey key) {
        if (key == null || !sameWorld() || !key.equals(position())) return;
        select(key);
        LandTradeClient.buy(client);
    }

    private void confirm(ClaimKey key, String action, String command, boolean release) {
        if (key == null) return;
        UUID expected = release && entry(key) != null ? entry(key).parcelId() : null;
        client.setScreen(new ConfirmScreen(yes -> {
            if (!sameWorld()) { client.setScreen(null); return; }
            client.setScreen(this);
            if (!yes) return;
            var current = entry(key);
            boolean valid = key.equals(position()) && synced &&
                    (release ? own(current) && Objects.equals(expected,current.parcelId()) : current == null);
            if (valid) client.getNetworkHandler().sendChatCommand(command);
            else LandQuotes.notice("区块状态或所在位置已变化，未执行" + action + "。");
        }, Text.literal("确认" + action + "脚下区块？"),
                Text.literal(key.dimension() + " · " + coords(key) + (release ? "。释放后将失去此区块的领地保护。" : "。服务器将重新核验占领资格。"))));
    }

    @Override public boolean mouseScrolled(double mx,double my,double amount) {
        if (mx >= panelX && mx < panelX+panelWidth && my >= geometry.listTop() && my < geometry.firstAction()-4 && amount!=0) {
            int old = offset;
            offset = Math.max(0,Math.min(offset+(amount<0?1:-1),Math.max(0,displayed.size()-visibleRows())));
            if (old!=offset) rebuild();
            return true;
        }
        return super.mouseScrolled(mx,my,amount);
    }

    @Override public void render(DrawContext context,int mx,int my,float delta) {
        renderBackground(context);
        int x = panelX+8;
        context.fill(panelX,5,panelX+panelWidth,height-2,0xEF121821);
        context.drawBorder(panelX,5,panelWidth,height-7,0xFF384657);
        context.fill(x,26,panelX+panelWidth-8,62,0xFF202D3B);
        context.drawTextWithShadow(textRenderer,title,x,12,0xFFE6F2FF);
        line(context,"脚下区块：" + (standing==null?"未确认":coords(standing)) + " · " + status(standing),x+5,31,0xFFEBF4FF);
        line(context,standing==null?"等待服务器世界确认":standing.dimension() + " · " + LandQuotes.summary(),x+5,46,0xFFACBED3);
        if (standing!=null && generation>0 && displayed.isEmpty() && visibleRows()>0)
            line(context,"当前维度没有你的领地。",x,96,0xFFACBED3);
        if (displayed.size() > visibleRows() && visibleRows() > 0) {
            int top = geometry.listTop(), bottom = geometry.firstAction()-5;
            int track = bottom-top, handle = Math.max(6, track*visibleRows()/displayed.size());
            int a = top + (track-handle)*offset/(displayed.size()-visibleRows());
            context.fill(panelX+panelWidth-5,top,panelX+panelWidth-3,bottom,0xFF354150);
            context.fill(panelX+panelWidth-5,a,panelX+panelWidth-3,a+handle,0xFF86A9CF);
        }
        super.render(context,mx,my,delta);
    }

    private void line(DrawContext context,String raw,int x,int y,int color) {
        context.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(raw,panelWidth-28),x,y,color);
    }
}
