package dev.afterfall.client;

import dev.afterfall.Afterfall;
import dev.afterfall.RoxyWardrobe;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.MultiBufferSource;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = Afterfall.MOD_ID, dist = Dist.CLIENT)
public final class RoxyClient {
    private Renderer survivor, turned;

    public RoxyClient(IEventBus bus) {
        bus.addListener(this::reload);
        InventoryClothes.register();
        NeoForge.EVENT_BUS.addListener(ClothMotion::update);
        NeoForge.EVENT_BUS.addListener(UndeadGait::tick);
        NeoForge.EVENT_BUS.addListener(this::render);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,new FirstPersonHands()::render);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST,this::beforePlayer);
        NeoForge.EVENT_BUS.addListener(this::afterPlayer);
        // The recorder is not packaged. Development runs opt in through the property.
        if(System.getProperty("afterfall.showcase")!=null)
            bus.addListener(net.neoforged.fml.event.lifecycle.FMLClientSetupEvent.class,e->e.enqueueWork(Showcase::install));
    }

    private void reload(EntityRenderersEvent.AddLayers event) {
        for(var skin:event.getSkins()){
            PlayerRenderer player=event.getSkin(skin);
            if(player!=null)player.addLayer(new ClothingLayer(player));
        }
        var village=event.getRenderer(net.minecraft.world.entity.EntityType.VILLAGER);
        if(village instanceof VillagerRenderer renderer)renderer.addLayer(new VillageClothes<>(renderer));
        var zombie=event.getRenderer(net.minecraft.world.entity.EntityType.ZOMBIE_VILLAGER);
        if(zombie instanceof ZombieVillagerRenderer renderer)renderer.addLayer(new VillageClothes<>(renderer));
        survivor = new Renderer(event.getContext(), false);
        turned = new Renderer(event.getContext(), true);
    }

    private static final class VillageClothes<T extends Mob,M extends net.minecraft.client.model.EntityModel<T>> extends RenderLayer<T,M>{
        final RoxyModel<Mob> clothes=new RoxyModel<>(false);
        VillageClothes(RenderLayerParent<T,M> parent){super(parent);}
        @Override public void render(PoseStack stack,MultiBufferSource buffers,int light,T mob,
                float swing,float amount,float partial,float age,float yaw,float pitch){
            if(mob.isBaby()||mob.isInvisible()||!hasClothes(mob))return;
            clothes.dress(mob,partial);
            var out=buffers.getBuffer(RenderType.entityCutoutNoCull(ClothingLayer.ATLAS));
            int uv=LivingEntityRenderer.getOverlayCoords(mob,0);
            if(getParentModel() instanceof net.minecraft.client.model.VillagerModel<?> v)
                clothes.folded(v.root(),stack,out,light,uv);
            else if(getParentModel() instanceof net.minecraft.client.model.HumanoidModel<?> h)
                clothes.overlay(h,stack,out,light,uv);
        }
    }

    private static boolean hasClothes(net.minecraft.world.entity.LivingEntity entity){
        for(var slot:dev.afterfall.RoxyWardrobe.Slot.values())if(!slot.get(entity).isEmpty())return true;
        return false;
    }

    public static boolean articulated(AbstractClientPlayer p){
        if(useAvatar(p))return supported(p);
        if(p.isInvisible()||p.isSpectator()||p.isSwimming()||p.isFallFlying()||p.isSleeping()||p.isPassenger()
                ||!p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty())return false;
        return supported(p);
    }
    static boolean supported(AbstractClientPlayer p){
        for(var side:net.minecraft.world.entity.HumanoidArm.values()){
            var item=Grip.stack(p,side);
            if(item.is(net.minecraft.world.item.Items.FILLED_MAP))return false;
            var grip=Grip.select(p,side);
            if(grip!=null && grip.kind==Grip.Kind.SPECIAL)return false;
        }
        return true;
    }
    static boolean gloves(AbstractClientPlayer p){
        var item=dev.afterfall.RoxyWardrobe.Slot.COAT.get(p);
        if(item.isEmpty())return false;
        var style=dev.afterfall.Style.of(item);
        if(style!=null && (style.vest()||style.summer()))return false;
        var hood=dev.afterfall.Hoodie.of(item);
        if(hood!=null && hood.cut==dev.afterfall.Hoodie.Cut.SUN)return false;
        return true;
    }
    static boolean useAvatar(AbstractClientPlayer p){
        if(!RoxyWardrobe.roxy(p) || p.isInvisible() || p.isSpectator())return false;
        for(var armor:p.getArmorSlots())if(!armor.isEmpty())return false;
        return true;
    }
    private static net.minecraft.client.model.geom.ModelPart[] parts(PlayerModel<?> model){
        return new net.minecraft.client.model.geom.ModelPart[]{
                model.rightArm,model.leftArm,model.rightSleeve,model.leftSleeve,model.body,model.jacket,
                model.head,model.hat,model.leftLeg,model.rightLeg,model.leftPants,model.rightPants};
    }
    private final java.util.Map<PlayerModel<?>,Integer> hidden=new java.util.WeakHashMap<>();
    private void beforePlayer(RenderLivingEvent.Pre<?,?> e){
        if(e.getEntity() instanceof AbstractClientPlayer p && e.getRenderer() instanceof PlayerRenderer renderer){
            boolean full=useAvatar(p);
            if(!full && !articulated(p))return;
            var model=renderer.getModel();
            var list=parts(model);
            int mask=0;
            for(int i=0;i<list.length;i++){
                if(list[i].skipDraw)mask|=1<<i;
                if(i<4 || full)list[i].skipDraw=true;
            }
            hidden.put(model,mask);
        }
    }
    private void afterPlayer(RenderLivingEvent.Post<?,?> e){
        if(e.getEntity() instanceof AbstractClientPlayer && e.getRenderer() instanceof PlayerRenderer renderer){
            var model=renderer.getModel();
            Integer mask=hidden.remove(model);
            if(mask==null)return;
            var list=parts(model);
            for(int i=0;i<list.length;i++)list[i].skipDraw=(mask & (1<<i))!=0;
        }
    }

    static final class ClothingLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
        final RoxyModel<AbstractClientPlayer> clothes=new RoxyModel<>(false,true);
        final RoxyModel<AbstractClientPlayer> avatar=new RoxyModel<>(false);
        static final ResourceLocation ATLAS=ResourceLocation.fromNamespaceAndPath("afterfall","textures/entity/roxy.png");
        ClothingLayer(PlayerRenderer parent){super(parent);}
        @Override public void render(PoseStack stack,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                float swing,float amount,float partial,float age,float yaw,float pitch){
            if(player.isInvisible()||player.isSpectator())return;
            if(useAvatar(player)){
                var parent=getParentModel();
                avatar.young=parent.young;
                avatar.crouching=parent.crouching;
                avatar.riding=parent.riding;
                avatar.attackTime=parent.attackTime;
                avatar.leftArmPose=parent.leftArmPose;
                avatar.rightArmPose=parent.rightArmPose;
                avatar.prepareMobModel(player,swing,amount,partial);
                avatar.setupAnim(player,swing,amount,age,yaw,pitch);
                stack.pushPose();
                float scale=RoxyModel.SCALE/.9375f;
                // The player renderer has already applied its own scale and translation.
                stack.translate(0,1.501f*(1-scale)-scale*RoxyModel.LEG_EXTRA/16,0);
                stack.scale(scale,scale,scale);
                avatar.renderToBuffer(stack,buffers.getBuffer(RenderType.entityCutoutNoCull(ATLAS)),light,
                        LivingEntityRenderer.getOverlayCoords(player,0),-1);
                if(supported(player))for(var side:HumanoidArm.values()){
                    var grip=side==HumanoidArm.LEFT?avatar.leftGrip:avatar.rightGrip;
                    if(grip==null)continue;
                    stack.pushPose();
                    avatar.toWrist(side,stack);
                    grip.draw(player,Grip.stack(player,side),side,stack,buffers,light);
                    stack.popPose();
                }
                stack.popPose();
                return;
            }
            boolean rig=articulated(player), dressed=hasClothes(player);
            if(!rig && !dressed)return;
            clothes.dress(player,partial);
            if(rig)clothes.playerArms(getParentModel(),player,swing,amount,age,partial);
            int uv=LivingEntityRenderer.getOverlayCoords(player,0);
            if(dressed)clothes.overlay(getParentModel(),stack,buffers.getBuffer(RenderType.entityCutoutNoCull(ATLAS)),light,uv,rig);
            if(rig)for(var side:net.minecraft.world.entity.HumanoidArm.values()){
                clothes.renderPlayerArm(player,side,stack,buffers,light,uv);
                var grip=side==net.minecraft.world.entity.HumanoidArm.LEFT?clothes.leftGrip:clothes.rightGrip;
                if(grip==null)continue;
                stack.pushPose();
                clothes.toWrist(side,stack);
                grip.draw(player,Grip.stack(player,side),side,stack,buffers,light);
                stack.popPose();
            }
        }
    }

    private void render(RenderLivingEvent.Pre<?, ?> event) {
        if (event.isCanceled() || event.getRenderer() instanceof Renderer ||
                !(event.getEntity() instanceof Mob mob) || mob.isBaby() ||
                !mob.hasCustomName() || !"Roxy".equals(mob.getCustomName().getString())) return;
        Renderer renderer = mob instanceof ZombieVillager ? turned : mob instanceof Villager ? survivor : null;
        if (renderer == null) return;
        event.setCanceled(true);
        renderer.render(mob, mob.getYRot(), event.getPartialTick(), event.getPoseStack(),
                event.getMultiBufferSource(), event.getPackedLight());
    }

    private static final class Renderer extends MobRenderer<Mob, RoxyModel<Mob>> {
        private final ResourceLocation texture;
        Renderer(EntityRendererProvider.Context ctx, boolean zombie) {
            super(ctx, new RoxyModel<>(zombie), .48f);
            texture = ResourceLocation.fromNamespaceAndPath("afterfall",
                    "textures/entity/roxy" + (zombie ? "_turned" : "") + ".png");
            addLayer(new net.minecraft.client.renderer.entity.layers.ItemInHandLayer<Mob,RoxyModel<Mob>>(this,ctx.getItemInHandRenderer()){
                @Override protected void renderArmWithItem(net.minecraft.world.entity.LivingEntity mob,
                        net.minecraft.world.item.ItemStack item, net.minecraft.world.item.ItemDisplayContext display,
                        net.minecraft.world.entity.HumanoidArm arm,PoseStack stack,MultiBufferSource buffers,int light){
                    if(item.isEmpty())return;
                    var model=getParentModel();
                    var grip=arm==net.minecraft.world.entity.HumanoidArm.LEFT?model.leftGrip:model.rightGrip;
                    if(grip==null || grip.kind==Grip.Kind.SPECIAL){
                        super.renderArmWithItem(mob,item,display,arm,stack,buffers,light);
                        return;
                    }
                    stack.pushPose();
                    model.toWrist(arm,stack);
                    grip.draw(mob,item,arm,stack,buffers,light);
                    stack.popPose();
                }
            });
        }

        @Override protected void scale(Mob entity,PoseStack stack,float partial){
            float scale=RoxyModel.SCALE;
            stack.translate(0,-scale*RoxyModel.LEG_EXTRA/16,0);
            stack.scale(scale,scale,scale);
        }
        @Override public ResourceLocation getTextureLocation(Mob entity) { return texture; }
    }
}
