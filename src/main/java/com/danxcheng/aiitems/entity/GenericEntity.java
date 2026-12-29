package com.danxcheng.aiitems.entity;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public class GenericEntity extends Entity {
    private static final EntityDataAccessor<String> DATA_CONTENT_ID =
            SynchedEntityData.defineId(GenericEntity.class, EntityDataSerializers.STRING);
    public int ageTicks;

    public GenericEntity(EntityType<?> type, Level level) {
        super(type, level);
        this.noPhysics = true;
        this.setNoGravity(true);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_CONTENT_ID, "");
    }

    public String getContentId() { return entityData.get(DATA_CONTENT_ID); }
    public void setContentId(String id) { entityData.set(DATA_CONTENT_ID, id == null ? "" : id); }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        setContentId(input.getStringOr("content_id", ""));
        ageTicks = input.getIntOr("age_ticks", 0);
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        output.putString("content_id", getContentId());
        output.putInt("age_ticks", ageTicks);
    }

    @Override
    public void tick() {
        super.tick();
        ageTicks++;
    }

    @Override
    public boolean isPickable() { return true; }

    @Override
    public boolean hurtServer(net.minecraft.server.level.ServerLevel level, net.minecraft.world.damagesource.DamageSource source, float amount) {
        return false;
    }
}
