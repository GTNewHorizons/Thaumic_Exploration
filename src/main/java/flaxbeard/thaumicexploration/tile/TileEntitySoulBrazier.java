package flaxbeard.thaumicexploration.tile;

import java.util.Objects;
import java.util.Random;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.util.ForgeDirection;

import com.mojang.authlib.GameProfile;

import flaxbeard.thaumicexploration.ThaumicExploration;
import flaxbeard.thaumicexploration.chunkLoader.ITXChunkLoader;
import flaxbeard.thaumicexploration.common.ConfigTX;
import flaxbeard.thaumicexploration.misc.SaveUtils;
import thaumcraft.api.ThaumcraftApiHelper;
import thaumcraft.api.TileThaumcraft;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.IEssentiaTransport;
import thaumcraft.api.visnet.VisNetHandler;
import thaumcraft.common.Thaumcraft;
import thaumcraft.common.blocks.BlockTaintFibres;
import thaumcraft.common.config.Config;
import thaumcraft.common.lib.network.PacketHandler;
import thaumcraft.common.lib.network.playerdata.PacketSyncWarp;
import thaumcraft.common.lib.utils.Utils;
import thaumcraft.common.lib.world.ThaumcraftWorldGenerator;

/**
 * Created by nekosune on 03/08/14.
 */
public class TileEntitySoulBrazier extends TileThaumcraft implements IEssentiaTransport, ITXChunkLoader {

    public int storedWarp;
    public int currentEssentia;
    public int currentVis;
    public boolean active;
    public GameProfile owner;
    public int tick;
    private static final int VisCapacity = 16;
    private static final int EssentiaCapacity = 16;
    public static int EssentiaRate = 1;
    public static int VisRate = 3;
    public ForgeChunkManager.Ticket heldChunk;

    @Override
    public void readCustomNBT(NBTTagCompound nbttagcompound) {
        super.readCustomNBT(nbttagcompound);
        storedWarp = nbttagcompound.getInteger("storedWarp");
        currentEssentia = nbttagcompound.getInteger("currentEssentia");
        currentVis = nbttagcompound.getInteger("currentVis");
        active = nbttagcompound.getBoolean("active");
        owner = NBTUtil.func_152459_a(nbttagcompound.getCompoundTag("owner"));
    }

    @Override
    public void writeCustomNBT(NBTTagCompound nbttagcompound) {
        super.writeCustomNBT(nbttagcompound);
        nbttagcompound.setInteger("storedWarp", storedWarp);
        nbttagcompound.setInteger("currentEssentia", currentEssentia);
        nbttagcompound.setInteger("currentVis", currentVis);
        nbttagcompound.setBoolean("active", active);
        if (owner != null) {
            NBTTagCompound gameProfile = new NBTTagCompound();
            NBTUtil.func_152460_a(gameProfile, owner);
            nbttagcompound.setTag("owner", gameProfile);
        }
    }

    public boolean setActive(EntityPlayer player) {
        if (worldObj.isRemote) {
            return false;
        }
        if (owner == null || !EntityPlayer.func_146094_a(player.getGameProfile()).equals(owner.getId())) {
            player.addChatComponentMessage(new ChatComponentTranslation("soulbrazier.invalidplayer"));
            return false;
        }
        if (!hasPower()) {
            player.addChatComponentMessage(new ChatComponentTranslation("soulbrazier.nopower"));
            return false;
        }
        if (this.getDistanceFrom(player.posX, player.posY, player.posZ) > 50) {
            player.addChatComponentMessage(new ChatComponentTranslation("soulbrazier.norange"));
            return false;
        }
        int playerWarp = Thaumcraft.proxy.getPlayerKnowledge().getWarpPerm(owner.getName());
        if (playerWarp <= 0) {
            player.addChatComponentMessage(new ChatComponentTranslation("soulbrazier.noWarp"));
            return false;
        }

        active = true;
        storedWarp += playerWarp;
        Thaumcraft.proxy.getPlayerKnowledge().setWarpPerm(owner.getName(), 0);
        player.addChatComponentMessage(new ChatComponentTranslation("soulbrazier.storeWarp"));
        worldObj.markBlockForUpdate(xCoord, yCoord, zCoord);

        return true;
    }

    @Override
    public void updateEntity() {

        super.updateEntity();

        if (this.owner != null && this.owner.getId() != null) {
            EntityPlayerMP onlinePlayer = SaveUtils.getPlayerByUUID(this.owner.getId());
            if (onlinePlayer != null && !Objects.equals(this.owner.getName(), onlinePlayer.getDisplayName())) {
                this.owner = onlinePlayer.getGameProfile();
            }
        }

        // 1800 is the least common multiple of all tick breakpoints, including the trig rendering stuff
        if (this.tick >= 1800) {
            this.tick = 0;
        }
        this.tick += 1;

        if (this.tick % 5 == 0) {
            if (this.currentVis < VisCapacity) {
                getVis();
            }
            if (this.currentEssentia < EssentiaCapacity) {
                getEssentia();
            }
        }

        if (active) {
            if (!worldObj.isRemote && heldChunk == null && ConfigTX.allowSBChunkLoading) addTicket();

            if (this.tick % 10 == 0 && ThaumicExploration.proxy.getIsReadyForWisp()) {
                ThaumicExploration.proxy.spawnActiveBrazierParticle(worldObj, xCoord, yCoord, zCoord, this.tick);
            }
            if (this.tick % 50 == 0) changeTaint();
            if (this.tick % 60 == 0) spendPower();

            if (!hasPower()) {
                active = false;

                if (!worldObj.isRemote) {
                    this.returnOwnersWarp();
                }
                worldObj.markBlockForUpdate(xCoord, yCoord, zCoord);
            }
        }
    }

    public void returnOwnersWarp() {
        if (this.owner == null) return;
        String ownerUsername = this.owner.getName();
        EntityPlayerMP player = SaveUtils.getPlayerByUsername(ownerUsername);
        if (player != null) {
            Thaumcraft.proxy.getPlayerKnowledge().addWarpPerm(ownerUsername, this.storedWarp);
            PacketHandler.INSTANCE.sendTo(new PacketSyncWarp(player, (byte) 0), player);
            player.addChatComponentMessage(new ChatComponentTranslation("soulbrazier.returnWarp"));
        } else {
            boolean success = false;
            for (int attempt = 0; attempt < 2 && !success; attempt++) {
                success = SaveUtils.addWarpPermOfflinePlayer(ownerUsername, this.storedWarp);
            }
            if (!success) {
                Thaumcraft.log
                        .error("Failed to return {} warp to {} from their Soul Brazier", this.storedWarp, this.owner);
                this.removeTicket(this.heldChunk);
                return;
            }
            Thaumcraft.log.info("Returned {} warp to {} from their Soul Brazier", this.storedWarp, this.owner);
        }
        this.storedWarp = 0;
        this.removeTicket(this.heldChunk);
    }

    private void getVis() {
        int drained = VisNetHandler.drainVis(this.worldObj, this.xCoord, this.yCoord, this.zCoord, Aspect.FIRE, 1);
        if (drained > 0) {
            this.currentVis += drained;
        }
    }

    public void getEssentia() {
        TileEntity connectable = ThaumcraftApiHelper
                .getConnectableTile(this.worldObj, this.xCoord, this.yCoord, this.zCoord, ForgeDirection.DOWN);
        if (connectable == null) {
            return;
        }
        IEssentiaTransport ic = (IEssentiaTransport) connectable;
        Aspect aspect = Aspect.DEATH;
        if (ic.canOutputTo(ForgeDirection.UP)
                && ic.getSuctionAmount(ForgeDirection.UP) < getSuctionAmount(ForgeDirection.DOWN)) {
            addEssentia(aspect, ic.takeEssentia(aspect, 1, ForgeDirection.UP), ForgeDirection.DOWN);
        }
    }

    public boolean hasPower() {
        return currentEssentia > 0 && currentVis > 0;
    }

    private void spendPower() {
        currentEssentia = Math.max(0, currentEssentia - EssentiaRate);
        currentVis = Math.max(0, currentVis - VisRate);
    }

    private void changeTaint() {
        Random rand = this.worldObj.rand;

        int x = this.xCoord + rand.nextInt(33) - 16;
        int y = this.yCoord + rand.nextInt(33) - 16;
        int z = this.zCoord + rand.nextInt(33) - 16;

        BiomeGenBase biome = this.worldObj.getBiomeGenForCoords(x, z);
        if (biome.biomeID != ThaumcraftWorldGenerator.biomeTaint.biomeID) {
            spawnTaintLightning(x, y, z);
            Utils.setBiomeAt(this.worldObj, x, z, ThaumcraftWorldGenerator.biomeTaint);
        }

        if (Config.hardNode && rand.nextBoolean()) {
            x = this.xCoord + rand.nextInt(33) - 16;
            y = this.yCoord + rand.nextInt(33) - 16;
            z = this.zCoord + rand.nextInt(33) - 16;
            spawnTaintLightning(x, y, z);
            BlockTaintFibres.spreadFibres(this.worldObj, x, y, z);
        }

        this.worldObj.markBlockForUpdate(this.xCoord, this.yCoord, this.zCoord);
    }

    private void spawnTaintLightning(int x, int y, int z) {
        float offsetX = (float) (Math.cos(Math.toRadians(this.tick * 3.0)) / 4.0);
        float offsetY = (float) (Math.sin(Math.toRadians(this.tick)) / 4.0);
        float offsetZ = (float) (Math.sin(Math.toRadians(this.tick * 3.0)) / 4.0);
        ThaumicExploration.proxy.spawnLightningBolt(
                worldObj,
                xCoord + 0.5F + offsetX,
                yCoord + 1.5F + offsetY,
                zCoord + 0.5F + offsetZ,
                x,
                y,
                z);
    }

    @Override
    public boolean isConnectable(ForgeDirection forgeDirection) {
        return forgeDirection == ForgeDirection.DOWN;
    }

    @Override
    public boolean canInputFrom(ForgeDirection forgeDirection) {
        return forgeDirection == ForgeDirection.DOWN;
    }

    @Override
    public boolean canOutputTo(ForgeDirection forgeDirection) {
        return false;
    }

    @Override
    public void setSuction(Aspect aspect, int i) {}

    @Override
    public Aspect getSuctionType(ForgeDirection forgeDirection) {
        return (forgeDirection == ForgeDirection.DOWN) ? Aspect.DEATH : null;
    }

    @Override
    public int getSuctionAmount(ForgeDirection forgeDirection) {
        return (forgeDirection == ForgeDirection.DOWN) ? 128 : 0;
    }

    @Override
    public int takeEssentia(Aspect aspect, int i, ForgeDirection forgeDirection) {
        return 0;
    }

    @Override
    public int addEssentia(Aspect aspect, int i, ForgeDirection forgeDirection) {
        int filled = EssentiaCapacity - currentEssentia;
        if (i < filled) {
            currentEssentia += i;
            filled = i;
        } else {
            currentEssentia = EssentiaCapacity;
        }
        this.worldObj.markBlockForUpdate(this.xCoord, this.yCoord, this.zCoord);
        return filled;
    }

    @Override
    public Aspect getEssentiaType(ForgeDirection forgeDirection) {
        return (forgeDirection == ForgeDirection.DOWN) ? Aspect.DEATH : null;
    }

    @Override
    public int getEssentiaAmount(ForgeDirection forgeDirection) {
        return 0;
    }

    @Override
    public int getMinimumSuction() {
        return 0;
    }

    @Override
    public boolean renderExtendedTube() {
        return false;
    }

    @Override
    public void forceChunkLoading(ForgeChunkManager.Ticket ticket) {
        if (ConfigTX.allowSBChunkLoading && this.active) {
            this.heldChunk = ticket;
            ForgeChunkManager.forceChunk(this.heldChunk, new ChunkCoordIntPair(this.xCoord >> 4, this.zCoord >> 4));
        } else {
            this.removeTicket(ticket);
        }
    }

    @Override
    public void addTicket() {
        ForgeChunkManager.Ticket newTicket = ForgeChunkManager
                .requestTicket(ThaumicExploration.instance, this.worldObj, ForgeChunkManager.Type.NORMAL);
        if (newTicket == null) return;
        newTicket.getModData().setInteger("xCoord", this.xCoord);
        newTicket.getModData().setInteger("yCoord", this.yCoord);
        newTicket.getModData().setInteger("zCoord", this.zCoord);
        newTicket.getModData().setBoolean("warpChunk", true);
        this.heldChunk = newTicket;
        ForgeChunkManager.forceChunk(this.heldChunk, new ChunkCoordIntPair(this.xCoord >> 4, this.zCoord >> 4));
    }

    @Override
    public void removeTicket(ForgeChunkManager.Ticket ticket) {
        if (ticket != null) {
            ForgeChunkManager.releaseTicket(ticket);
            if (ticket == this.heldChunk) {
                this.heldChunk = null;
            }
        }
    }
}
