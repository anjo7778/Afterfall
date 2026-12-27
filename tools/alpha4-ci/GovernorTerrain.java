package dev.afterfall;

import dev.afterfall.GovernorAnnex.*;
import dev.afterfall.GovernorReports.*;
import dev.afterfall.GovernorSurvey.Box;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Opt-in GameTest adapter for one flat, cleared clinic envelope and a paved approach.
 * An unknown column withholds the whole suggestion. Never requests tickets or edits terrain. */
final class GovernorTerrain {
    private final SettlementData data;
    private final Settlement site;
    private final Frame frame;
    private final Survey layout;
    private Request active;
    private List<BlockState> observed;

    GovernorTerrain(SettlementData data, Settlement site, Frame frame, Survey layout) {
        this.data=data;
        this.site=site;
        this.frame=frame;
        this.layout=layout;
    }

    private List<BlockState> read(ServerLevel level,Player owner) {
        if (!level.getServer().isSameThread() || owner==null || owner.level()!=level || !frame.matches(site)
                || data.settlement(site.id())!=site || !owner.getUUID().equals(frame.founder())
                || !layout.matches(frame) || !GovernorSurvey.required(data,site)) return null;
        var b=layout.bounds();
        int y=frame.world(frame.localHome()).getY();
        long tick=level.getGameTime();
        if (!GovernorSurvey.complete(level,b,y,6)) return null;
        var cells=new ArrayList<BlockState>();
        for (int x=b.left();x<=b.right();x++) for (int z=b.north();z<=b.south();z++) {
            boolean road=false;
            for (var r:layout.roads()) if (r.area().contains(x,z)) road=true;
            var chunk=level.getChunkSource().getChunkNow(x>>4,z>>4);
            if (chunk==null) return null;
            for (int dy=-2;dy<=6;dy++) {
                var pos=new BlockPos(x,y+dy,z);
                if (!level.mayInteract(owner,pos)) return null;
                var state=chunk.getBlockState(pos);
                if (state.hasBlockEntity() || !state.getFluidState().isEmpty() || state.isSignalSource()) return null;
                boolean soil=state.is(Blocks.STONE) || state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK);
                if (dy==-2 ? !soil : dy==-1 ? (road ? !state.is(Blocks.COBBLESTONE) : !soil) : !state.isAir())
                    return null;
                cells.add(state);
            }
        }
        return tick==level.getGameTime() && GovernorSurvey.complete(level,b,y,6) ? cells : null;
    }

    boolean observe(ServerLevel level,Player owner) {
        if (!level.getServer().isSameThread()) return false;
        active=null;
        if (!layout.declined().isEmpty() || !layout.pending().isEmpty()) return false;
        observed=read(level,owner);
        if (observed==null) return false;
        active=data.reports.observe(level,site,owner,frame,layout);
        return active!=null;
    }

    boolean decline(ServerLevel level,Player owner,Answer answer) {
        return advise(level,owner).filter(rows->rows.contains(answer)).isPresent()
                && data.lots.declineClinic(level,site,owner,active,answer);
    }

    Optional<List<Answer>> advise(ServerLevel level,Player owner) {
        if (!level.getServer().isSameThread() || active==null) return Optional.empty();
        if (active.tick()==level.getGameTime() && observed.equals(read(level,owner))) {
            var result=data.reports.advise(level,site,owner,active);
            if (result.isPresent()) return result;
        }
        active=null;
        observed=null;
        return Optional.empty();
    }
}
