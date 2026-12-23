package site.zefx.jianghu;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.List;

/** 文化村庄保护区与交互：非管理员不能破坏/改动村庄，右键公告板/村长打开面板，攻击村长守卫有惩罚。 */
final class VillageProtection implements Listener {
    private final VillageManager manager;
    private final JiangHu plugin;

    VillageProtection(VillageManager manager) {
        this.manager = manager;
        this.plugin = manager.plugin;
    }

    private static boolean admin(Player p) {
        return p != null && AdminMode.active(p);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (admin(e.getPlayer())) return;
        if (manager.protects(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (admin(e.getPlayer())) return;
        if (manager.protects(e.getBlockPlaced().getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> manager.protects(b.getLocation()));
    }

    @EventHandler
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> manager.protects(b.getLocation()));
    }

    private boolean pistonHits(List<Block> blocks, BlockFace dir) {
        for (Block b : blocks) {
            if (manager.protects(b.getLocation()) || manager.protects(b.getRelative(dir).getLocation())) return true;
        }
        return false;
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (pistonHits(e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (pistonHits(e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent e) {
        if (manager.protects(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (admin(e.getPlayer())) return;
        Block b = e.getBlock();
        if (b == null) b = e.getIgnitingBlock();
        if (b != null && manager.protects(b.getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (manager.protects(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (manager.protects(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) {
        if (manager.protects(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (admin(e.getPlayer())) return;
        Block b = e.getBlock();
        if (manager.protects(b.getLocation()) || manager.protects(b.getRelative(e.getBlockFace()).getLocation()))
            e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (admin(e.getPlayer())) return;
        Block b = e.getBlock();
        if (manager.protects(b.getLocation()) || manager.protects(b.getRelative(e.getBlockFace()).getLocation()))
            e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock();
        Village v = manager.boardAt(b.getWorld(), b.getX(), b.getY(), b.getZ());
        if (v == null) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) manager.openVillage(p, v.id);
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onSignChange(SignChangeEvent e) {
        if (manager.boardAt(e.getBlock().getWorld(), e.getBlock().getX(), e.getBlock().getY(), e.getBlock().getZ()) != null)
            e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Entity ent = e.getRightClicked();
        if (!"elder".equals(manager.roleOf(ent))) return;
        e.setCancelled(true);
        String vid = manager.villageIdOf(ent);
        if (vid == null) return;
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) manager.openVillage(p, vid);
        }, 3L);
    }

    /** 村长无敌（setInvulnerable），普通攻击不会触发伤害事件；在挥拳时就拦下并记惩罚 */
    @EventHandler(ignoreCancelled = true)
    public void onPreAttack(PrePlayerAttackEntityEvent e) {
        Entity victim = e.getAttacked();
        String role = manager.roleOf(victim);
        if (!"elder".equals(role) && !"guard".equals(role)) return;
        Player p = e.getPlayer();
        if (admin(p)) return;
        e.setCancelled(true);
        Village v = manager.villageOfEntity(victim);
        if (v != null) manager.attackPenalty(v, p);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Entity victim = e.getEntity();
        String role = manager.roleOf(victim);
        if (!"elder".equals(role) && !"guard".equals(role)) return;
        e.setCancelled(true);
        if (!(e.getDamager() instanceof Player p)) return;
        if (AdminMode.active(p)) return;
        Village v = manager.villageOfEntity(victim);
        if (v != null) manager.attackPenalty(v, p);
    }
}
