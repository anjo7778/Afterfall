package dev.afterfall;

import java.util.Comparator;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.*;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Server-authoritative land transport. Vanilla passenger input supplies the axes. */
final class Rover extends VehicleEntity {
    private static final EntityDataAccessor<Boolean> TRUCK=SynchedEntityData.defineId(Rover.class,EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> FLIPPED=SynchedEntityData.defineId(Rover.class,EntityDataSerializers.BOOLEAN);
    private static Supplier<Item> pickup,sedan;
    final double[] springs=new double[4];
    double pitch,roll,travel,speed;
    private Vec3 waypoint;
    private net.minecraft.world.level.pathfinder.Path route;
    private BlockPos destination;
    private int routeUntil,routeDriver;
    private double cargoMass=-1;
    private final BlockPos.MutableBlockPos contact=new BlockPos.MutableBlockPos();
    private int expires,leanTicks,interpolation;
    private double tx,ty,tz;
    private float yaw;
    private final SimpleContainer cargo=new SimpleContainer(9) {
        @Override public void setChanged() { cargoMass=-1; super.setChanged(); }
        @Override public boolean stillValid(Player p) { return Rover.this.isAlive() && Rover.this.distanceToSqr(p)<36; }
    };

    static void register(DeferredRegister.Items items) {
        pickup=items.register("pickup",()->new Kit(true));
        sedan=items.register("sedan",()->new Kit(false));
    }
    static final class Kit extends Item {
        final boolean truck;
        Kit(boolean truck) { super(new Properties().stacksTo(1)); this.truck=truck; }
        @Override public InteractionResult useOn(UseOnContext context) {
            var p=context.getPlayer();
            var level=context.getLevel();
            if (p==null || !p.mayBuild() || !level.mayInteract(p,context.getClickedPos())) return InteractionResult.PASS;
            if (!level.isClientSide) {
                var vehicle=Population.ROVER.get().create(level);
                var pos=context.getClickLocation();
                vehicle.moveTo(pos.x,pos.y+.05,pos.z,p.getYRot(),0);
                vehicle.entityData.set(TRUCK,truck);
                if (!level.noCollision(vehicle) || !level.addFreshEntity(vehicle)) return InteractionResult.FAIL;
                if (!p.isCreative()) context.getItemInHand().shrink(1);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }

    Rover(EntityType<? extends Rover> type,Level level) { super(type,level); }
    boolean truck() { return entityData.get(TRUCK); }
    boolean flipped() { return entityData.get(FLIPPED); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(TRUCK,true);
        b.define(FLIPPED,false);
    }
    @Override protected Item getDropItem() { return (truck()?pickup:sedan).get(); }
    @Override public float maxUpStep() { return flipped()?0:truck()?1.05F:.625F; }
    @Override public boolean isPickable() { return !isRemoved(); }
    @Override public boolean canBeCollidedWith() { return true; }
    @Override public boolean canCollideWith(Entity other) { return other.canBeCollidedWith() && !isPassengerOfSameVehicle(other); }
    @Override protected Vec3 getPassengerAttachmentPoint(Entity rider,EntityDimensions size,float partial) {
        return new Vec3(0,.86,.12);
    }
    @Override protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putBoolean("Pickup",truck());
        tag.putBoolean("Overturned",flipped());
        tag.put("Cargo",cargo.createTag(registryAccess()));
    }
    @Override protected void readAdditionalSaveData(CompoundTag tag) {
        entityData.set(TRUCK,tag.getBoolean("Pickup"));
        entityData.set(FLIPPED,tag.getBoolean("Overturned"));
        cargo.fromTag(tag.getList("Cargo",10),registryAccess());
    }
    @Override public void remove(RemovalReason reason) {
        if (!level().isClientSide && reason.shouldDestroy() && !isRemoved())
            Containers.dropContents(level(),this,cargo);
        super.remove(reason);
    }
    @Override public InteractionResult interact(Player p,InteractionHand hand) {
        if (p.isSpectator()) return InteractionResult.PASS;
        if (level().isClientSide) return InteractionResult.SUCCESS;
        var stack=p.getItemInHand(hand);
        if (flipped()) {
            if (stack.is(Items.IRON_INGOT) && onGround()) {
                entityData.set(FLIPPED,false);
                leanTicks=0;
                if (!p.isCreative()) stack.shrink(1);
            } else tell(p,"Use an iron ingot to right the vehicle");
        } else if (stack.is(Items.CHEST)) {
            p.openMenu(new SimpleMenuProvider((id,inv,user)->new ChestMenu(MenuType.GENERIC_9x1,id,inv,cargo,1),
                    Component.literal("Vehicle cargo")));
        } else if (stack.is(Afterfall.TERMINAL.get())) {
            if (getFirstPassenger() instanceof Survivor s && s.squad.belongs(p)) {
                s.stopRiding();
                waypoint=null;
                tell(p,"Driver released");
            } else if (!isVehicle()) {
                var candidate=level().getEntitiesOfClass(Survivor.class,getBoundingBox().inflate(6),
                        s->s.isAlive() && s.squad.assigned() && s.squad.belongs(p) && !s.isPassenger()
                        && !Infection.offDuty(s) && s.hasLineOfSight(this)).stream()
                        .min(Comparator.comparingDouble(s->distanceToSqr(s)));
                if (candidate.isPresent() && candidate.get().startRiding(this)) tell(p,"Driver following squad orders");
                else tell(p,"Bring a recruited survivor within six blocks");
            }
        } else if (!isVehicle()) p.startRiding(this);
        return InteractionResult.CONSUME;
    }
    private static void tell(Player p,String text) { p.displayClientMessage(Component.literal(text),true); }

    void pilot(Survivor driver,Vec3 goal) {
        waypoint=null;
        var target=BlockPos.containing(goal);
        if (driver!=getFirstPassenger() || !driver.squad.assigned() || Infection.offDuty(driver)
                || !level().hasChunkAt(target) || horizontal(goal)<2.5) { route=null; return; }
        if (route==null || tickCount>=routeUntil || driver.getId()!=routeDriver || !target.equals(destination)) {
            driver.getNavigation().stop();
            route=driver.getNavigation().createPath(target,1);
            if (route==null) return;
            routeDriver=driver.getId();
            destination=target;
            routeUntil=tickCount+36;
        }
        // A driver can travel past multiple nodes between squad updates.
        int start=route.getNextNodeIndex();
        double nearest=Double.MAX_VALUE;
        for (int i=start;i<Math.min(start+6,route.getNodeCount());i++) {
            var node=route.getNode(i);
            double dx=node.x+.5-getX(), dz=node.z+.5-getZ();
            double distance=dx*dx+dz*dz;
            if (distance<nearest) { nearest=distance; route.setNextNodeIndex(i); }
        }
        while (!route.isDone()) {
            var next=Vec3.atBottomCenterOf(route.getNextNodePos());
            if (horizontal(next)>=1) break;
            route.advance();
        }
        for (int i=route.getNextNodeIndex();i<route.getNodeCount();i++) {
            var next=Vec3.atBottomCenterOf(route.getNodePos(i));
            if (!level().hasChunkAt(route.getNodePos(i)) || horizontal(next)>25) { route=null; break; }
            waypoint=next;
            if (horizontal(next)>=9) break;
        }
        if (waypoint==null) route=null;
        expires=tickCount+30;
    }
    private double horizontal(Vec3 v) { return position().subtract(v).horizontalDistanceSqr(); }

    static double grip(BlockState b,boolean wet) {
        double g=b.getBlock() instanceof RoadBed road?switch(road.surface) {
            case GRAVEL -> .91;
            case DECK -> .87;
            case DIRT -> .81;
            default -> .71;
        }:b.is(Blocks.BLACK_CONCRETE)||b.is(Blocks.GRAY_CONCRETE)?1:
                b.is(Blocks.MUD)||b.is(Blocks.SOUL_SAND)?.28:b.is(BlockTags.ICE)?.14:
                b.is(Blocks.SNOW)||b.is(Blocks.SNOW_BLOCK)?.37:b.is(BlockTags.SAND)?.46:
                b.is(Blocks.GRAVEL)?.83:b.is(Blocks.DIRT_PATH)?.77:.60;
        return wet?g*(g<.85?.72:.88):g;
    }
    double suspension() {
        Vec3 f=Vec3.directionFromRotation(0,getYRot());
        var pos=contact;
        int top=Mth.floor(getY()+.68),bottom=Mth.floor(getY()-1.2);
        double traction=0;
        boolean wet=!level().isClientSide && level().isRaining() && level().isRainingAt(blockPosition().above());
        for (int i=0;i<4;i++) {
            double along=i<2?.95:-.95,across=i%2==0?.72:-.72;
            int wx=Mth.floor(getX()+f.x*along+f.z*across),wz=Mth.floor(getZ()+f.z*along-f.x*across);
            double delta=-.65;
            if (level().hasChunkAt(pos.set(wx,top,wz))) for (int y=top;y>=bottom;y--) {
                pos.setY(y);
                var b=level().getBlockState(pos);
                if (b.isAir()) continue;
                var shape=b.getCollisionShape(level(),pos);
                if (shape.isEmpty()) continue;
                double rise=y+shape.max(net.minecraft.core.Direction.Axis.Y)-getY();
                if (rise<=1.05 && rise>=-.8) {
                    delta=rise;
                    if (!level().isClientSide) traction+=grip(b,wet);
                }
                break;
            }
            springs[i]+=(delta-springs[i])*.38;
        }
        pitch+=((springs[0]+springs[1]-springs[2]-springs[3])*.24-pitch)*.3;
        roll+=((springs[0]+springs[2]-springs[1]-springs[3])*.32-roll)*.3;
        return traction*.25;
    }

    @Override public void lerpTo(double x,double y,double z,float angle,float tilt,int steps) {
        tx=x; ty=y; tz=z; yaw=angle; interpolation=Math.max(1,steps);
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide) {
            if (interpolation>0) {
                double t=1.0/interpolation--;
                setPos(Mth.lerp(t,getX(),tx),Mth.lerp(t,getY(),ty),Mth.lerp(t,getZ(),tz));
                setYRot(getYRot()+Mth.wrapDegrees(yaw-getYRot())*(float)t);
            }
            travel+=Math.hypot(getX()-xo,getZ()-zo);
            if (isVehicle() || tickCount%8==1) suspension();
            return;
        }
        if (getHurtTime()>0) setHurtTime(getHurtTime()-1);
        if (getDamage()>0) setDamage(Math.max(0,getDamage()-1));
        if (!isVehicle() && onGround() && Math.abs(speed)<.001 && tickCount%10!=1) return;
        double grip=suspension();
        double throttle=0,turn=0;
        var driver=getFirstPassenger();
        if (driver instanceof Player p) {
            throttle=p.zza;
            turn=-p.xxa;
        } else if (driver instanceof Survivor s && s.squad.assigned() && !Infection.offDuty(s)
                && waypoint!=null && tickCount<expires && horizontal(waypoint)>.55) {
            var d=waypoint.subtract(position());
            double error=Mth.wrapDegrees(Math.toDegrees(Math.atan2(-d.x,d.z))-getYRot());
            turn=Math.clamp(error/28,-1,1);
            throttle=Math.abs(error)>55?0:.54;
            if (Math.abs(error)>55) setYRot(getYRot()+(float)turn*5);
            var ahead=getBoundingBox().move(Vec3.directionFromRotation(0,getYRot()).scale(1.6));
            if (!level().getEntitiesOfClass(LivingEntity.class,ahead,e->e!=driver && e.isAlive()).isEmpty()) throttle=0;
        }
        double mass=(truck()?1.24:1)+cargoWeight();
        if (flipped() || isInWater()) throttle=0;
        double limit=(truck()?.66:.83)*grip*(throttle<0?.45:1);
        double goal=throttle*limit;
        double acceleration=(throttle==0?.078:.039)*grip/mass;
        if (onGround()) {
            speed+=Math.clamp(goal-speed,-acceleration,acceleration);
            if (throttle!=0) speed-=pitch*.023;
            speed*=throttle==0?.84:.992;
            speed=Math.clamp(speed,-.5,.95);
            setYRot(getYRot()+(float)(turn*grip*Math.clamp(speed*25,-6,6)));
        } else speed*=.98;
        double lean=Math.abs(roll+turn*speed*Math.abs(speed)*.62*mass);
        if (lean>.68 && onGround() && Math.abs(speed)>.15) leanTicks++; else leanTicks=0;
        if (leanTicks>3) {
            entityData.set(FLIPPED,true);
            ejectPassengers();
            speed=0;
        }
        Vec3 heading=Vec3.directionFromRotation(0,getYRot());
        var movement=heading.scale(speed).add(0,Math.max(-1.8,getDeltaMovement().y-.08),0);
        if (!level().hasChunkAt(BlockPos.containing(position().add(heading.scale(speed*5))))) {
            speed=0; movement=movement.multiply(0,1,0);
        }
        setDeltaMovement(movement);
        move(MoverType.SELF,movement);
        if (horizontalCollision) { speed*=.25; route=null; waypoint=null; }
    }

    double cargoWeight() {
        if (cargoMass>=0) return cargoMass;
        double weight=0;
        for (int i=0;i<cargo.getContainerSize();i++) {
            var s=cargo.getItem(i);
            if (!s.isEmpty()) weight+=.065*s.getCount()/s.getMaxStackSize();
        }
        cargoMass=weight;
        return weight;
    }
}
