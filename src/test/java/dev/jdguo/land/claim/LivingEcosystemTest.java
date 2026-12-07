package dev.jdguo.land.claim;

import dev.jdguo.land.integration.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.nbt.NbtByte;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class LivingEcosystemTest {
    final String dim="minecraft:overworld";
    final UUID owner=UUID.randomUUID(), buyer=UUID.randomUUID(), bot=UUID.randomUUID();
    ClaimMap map;
    @BeforeEach void setup() { map=new ClaimMap(); map.claim(dim,0,0,owner,"Owner",32); }
    @AfterEach void cleanup() { ClaimGates.resetForTests(); LandEvents.resetForTests(); }
    ClaimMap.Result transfer(ClaimMap.PeaceState state) {
        return map.transferIndependentSingleChunkPeaceful(owner,owner,buyer,"Buyer",dim,0,0,"sale:1",32,()->state);
    }
    @Test void isolatedTransferIsWholeAndAtomic() {
        UUID parcel=map.get(dim,0,0).parcelId();
        map.trust(dim,0,0,owner,bot,"Bot");
        assertTrue(transfer(ClaimMap.PeaceState.PEACEFUL).succeeded());
        assertEquals(buyer,map.get(dim,0,0).owner());
        assertEquals(parcel,map.get(dim,0,0).parcelId());
        assertEquals(1,map.inParcel(parcel).size());
        assertFalse(map.get(dim,0,0).isMember(bot));
    }
    @Test void multiChunkDeniedWithoutMutation() {
        map.claimJoin(dim,1,0,owner,"Owner",32,map.get(dim,0,0).parcelId());
        var before=map.toNbt();
        assertEquals(ClaimMap.Denial.NOT_SINGLE_CHUNK,transfer(ClaimMap.PeaceState.PEACEFUL).denial());
        assertEquals(before,map.toNbt());
    }
    @Test void separateAdjacentParcelDeniedButDiagonalAllowed() {
        map.claim(dim,1,0,owner,"Owner",32);
        assertEquals(ClaimMap.Denial.CONTIGUOUS_HOMESTEAD,transfer(ClaimMap.PeaceState.PEACEFUL).denial());
        map.abandon(dim,1,0,owner); map.claim(dim,1,1,owner,"Owner",32);
        assertTrue(transfer(ClaimMap.PeaceState.PEACEFUL).succeeded());
    }
    @Test void warUnknownAndFlagsDenied() {
        assertEquals(ClaimMap.Denial.WARTIME,transfer(ClaimMap.PeaceState.WARTIME).denial());
        assertEquals(ClaimMap.Denial.CONTESTED,transfer(ClaimMap.PeaceState.CONTESTED).denial());
        assertEquals(ClaimMap.Denial.CONTESTED,transfer(ClaimMap.PeaceState.UNKNOWN).denial());
        map.get(dim,0,0).putFlag("Occupation",NbtByte.ONE);
        assertEquals(ClaimMap.Denial.CONTESTED,transfer(ClaimMap.PeaceState.PEACEFUL).denial());
        assertEquals(owner,map.get(dim,0,0).owner());
    }
    @Test void gateDenialAndChangedPeaceAreAtomic() {
        AtomicInteger reads=new AtomicInteger();
        var before=map.toNbt();
        var result=map.transferIndependentSingleChunkPeaceful(owner,owner,buyer,"Buyer",dim,0,0,"sale",32,
            ()->reads.incrementAndGet()==1 ? ClaimMap.PeaceState.PEACEFUL : ClaimMap.PeaceState.WARTIME);
        assertFalse(result.succeeded()); assertEquals(before,map.toNbt());
        ClaimGates.register(new ClaimGate() {
            public boolean allowTransfer(UUID a,Claim c,UUID b,String r) { return false; }
        });
        assertFalse(transfer(ClaimMap.PeaceState.PEACEFUL).succeeded()); assertEquals(before,map.toNbt());
    }
    ConstructionPermits.Permit permit(String id) {
        return new ConstructionPermits.Permit(id,owner,bot,dim,new BlockPos(1,60,1),new BlockPos(8,65,8),100,"project");
    }
    boolean place(BlockPos pos,boolean empty,long tick) {
        return map.constructionPermits().allowsPlacement(map,bot,dim,pos,empty,tick,p->true);
    }
    @Test void placementOnlyInsideBoxAndReload() {
        assertTrue(map.constructionPermits().grant(map,permit("a"),0,p->true));
        assertTrue(place(new BlockPos(2,61,2),true,1));
        assertFalse(place(new BlockPos(9,61,2),true,1));
        assertFalse(place(new BlockPos(2,61,2),false,1));
        // Break and container paths retain the original general protection decision.
        assertFalse(map.allowsChange(dim,2,2,bot,false));
        map=ClaimMap.fromNbt(map.toNbt());
        assertTrue(place(new BlockPos(2,61,2),true,1));
        assertFalse(map.allowsChange(dim,2,2,bot,false));
    }
    @Test void cancelCompleteTimeoutAndContractInvalidation() {
        for(String id:new String[]{"cancel","complete","timeout","invalid"}) {
            assertTrue(map.constructionPermits().grant(map,permit(id),0,p->true));
            if(id.equals("cancel") || id.equals("complete")) map.constructionPermits().revoke(id,id);
            else map.constructionPermits().status(map,id,id.equals("timeout")?100:1,p->false);
            assertNotEquals("active",map.constructionPermits().status(map,id,1,p->true));
        }
        assertFalse(place(new BlockPos(2,61,2),true,1));
    }
    @Test void ownerChangeRevokesPermanentlyEvenIfReturned() {
        assertTrue(map.constructionPermits().grant(map,permit("a"),0,p->true));
        assertTrue(map.transfer(dim,0,0,owner,buyer,"Buyer",32).succeeded());
        assertTrue(map.transfer(dim,0,0,buyer,owner,"Owner",32).succeeded());
        assertEquals("ownership_change",map.constructionPermits().status(map,"a",1,p->true));
        assertFalse(place(new BlockPos(2,61,2),true,1));
    }
    @Test void nonOwnerGovernmentAndLimitDenyWithoutChanges() {
        var before=map.toNbt();
        assertEquals(ClaimMap.Denial.NOT_OWNER,map.transferIndependentSingleChunkPeaceful(bot,owner,buyer,
            "Buyer",dim,0,0,"sale",32,()->ClaimMap.PeaceState.PEACEFUL).denial());
        assertEquals(before,map.toNbt());
        assertEquals(ClaimMap.Denial.NOT_PRIVATE,map.transferIndependentSingleChunkPeaceful(owner,owner,
            GovernmentOwner.ID,"Government",dim,0,0,"sale",32,()->ClaimMap.PeaceState.PEACEFUL).denial());
        map.claim(dim,10,10,buyer,"Buyer",32);
        before=map.toNbt();
        assertEquals(ClaimMap.Denial.AT_LIMIT,map.transferIndependentSingleChunkPeaceful(owner,owner,buyer,
            "Buyer",dim,0,0,"sale",1,()->ClaimMap.PeaceState.PEACEFUL).denial());
        assertEquals(before,map.toNbt());
    }
    @Test void wrongActorDimensionAndDeadlineNeverPlace() {
        assertTrue(map.constructionPermits().grant(map,permit("a"),0,p->true));
        assertFalse(map.constructionPermits().allowsPlacement(map,buyer,dim,new BlockPos(2,61,2),true,1,p->true));
        assertFalse(map.constructionPermits().allowsPlacement(map,bot,"minecraft:the_nether",
            new BlockPos(2,61,2),true,1,p->true));
        assertFalse(place(new BlockPos(2,61,2),true,100));
        map=ClaimMap.fromNbt(map.toNbt());
        assertEquals("timeout",map.constructionPermits().status(map,"a",1,p->true));
    }
    @Test void seizureAndAbandonRevoke() {
        assertTrue(map.constructionPermits().grant(map,permit("a"),0,p->true));
        assertTrue(map.seizeChunk(dim,0,0,buyer,"Buyer",32,"seize").succeeded());
        assertEquals("ownership_change",map.constructionPermits().status(map,"a",1,p->true));
        map.transfer(dim,0,0,buyer,owner,"Owner",32);
        assertTrue(map.constructionPermits().grant(map,permit("b"),0,p->true));
        map.abandon(dim,0,0,owner);
        assertEquals("ownership_change",map.constructionPermits().status(map,"b",1,p->true));
    }
    @Test void tickRefreshAndFailedAuthorityRevokeWithoutChangingOwnerRights() {
        assertTrue(map.constructionPermits().grant(map,permit("a"),0,p->true));
        assertTrue(map.constructionPermits().refresh(map,100,p->true));
        assertEquals("timeout",map.constructionPermits().status(map,"a",100,p->true));
        assertTrue(map.allowsChange(dim,2,2,owner,false));
        assertFalse(map.constructionPermits().grant(map,permit("b"),0,p->{throw new IllegalStateException();}));
        assertTrue(map.constructionPermits().grant(map,permit("c"),0,p->true));
        assertFalse(map.constructionPermits().allowsPlacement(map,bot,dim,new BlockPos(2,61,2),true,1,
            p->{throw new IllegalStateException();}));
        assertEquals("contract_inactive",map.constructionPermits().status(map,"c",1,p->true));
    }
    @Test void chunkCarveForWarAlsoRevokes() {
        map.claimJoin(dim,1,0,owner,"Owner",32,map.get(dim,0,0).parcelId());
        assertTrue(map.constructionPermits().grant(map,permit("a"),0,p->true));
        assertTrue(map.transferChunks(owner,java.util.List.of(new ClaimKey(dim,0,0)),buyer,"Buyer",32,
            "bot-war:"+UUID.randomUUID(),()->true).succeeded());
        assertEquals("ownership_change",map.constructionPermits().status(map,"a",1,p->true));
        assertEquals(owner,map.get(dim,1,0).owner());
    }
    @Test void invalidContractAndNonOwnerBoxCannotGrant() {
        assertFalse(map.constructionPermits().grant(map,permit("a"),0,p->false));
        map.abandon(dim,0,0,owner);
        assertFalse(map.constructionPermits().grant(map,permit("b"),0,p->true));
    }
}
