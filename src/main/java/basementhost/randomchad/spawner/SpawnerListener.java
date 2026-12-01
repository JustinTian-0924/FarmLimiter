package basementhost.randomchad.spawner;

import basementhost.randomchad.FarmLimiterPlugin;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.SpawnerSpawnEvent;
import org.bukkit.event.world.ChunkLoadEvent;

import java.util.Map;

public class SpawnerListener implements Listener {

	private final SpawnerManager spawnerManager;
	private final FarmLimiterPlugin plugin;

	public SpawnerListener(FarmLimiterPlugin plugin, SpawnerManager spawnerManager) {
		this.plugin = plugin;
		this.spawnerManager = spawnerManager;
	}

	@EventHandler(priority = EventPriority.LOWEST)
	public void onSpawnerSpawn(SpawnerSpawnEvent event) {
		if (!spawnerManager.isEnabled()) {
			return;
		}

		if (event.isCancelled()) {
			return;
		}

		CreatureSpawner spawner = event.getSpawner();

		if (spawner == null) {
			return;
		}
		World world = event.getEntity().getWorld();
		spawnerManager.applySpawnerSettings(world, spawner);

		Location spawnerLocation = spawnerManager.getSpawnerLocation(world, spawner);
		EntityType entityType = event.getEntityType();

		boolean allowed = spawnerManager.tryConsumeSpawnerResource(spawnerLocation, entityType);
		int remainingResource = spawnerManager.getRemainingResource(spawnerLocation, entityType);

		if (spawnerManager.shouldLogSpawnerSpawnAttempts()) {
			Bukkit.getLogger().info(
					"[SpawnerDebug] Spawn attempt: " +
							entityType.name() +
							" at " +
							spawnerManager.formatLocation(spawnerLocation) +
							", allowed=" + allowed +
							", remainingResource=" + remainingResource
			);
		}

		if (!allowed) {
			event.setCancelled(true);
			sendEmptySpawnerActionbar(spawnerLocation, entityType);
			if (spawnerManager.shouldLogCancelledSpawnerSpawns()) {
				Bukkit.getLogger().info(
						"[SpawnerDebug] Cancelled spawner spawn: " +
								entityType.name() +
								" at " +
								spawnerManager.formatLocation(spawnerLocation) +
								", remainingResource=" + remainingResource
				);
			}
		}
	}

	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onSpawnerPlace(BlockPlaceEvent event) {
		if (!spawnerManager.isEnabled()) {
			return;
		}

		Block placedBlock = event.getBlockPlaced();
		BlockState blockState = placedBlock.getState();

		if (!(blockState instanceof CreatureSpawner spawner)) {
			return;
		}

		spawnerManager.applySpawnerSettings(placedBlock.getWorld(), spawner);
	}

	@EventHandler(priority = EventPriority.MONITOR)
	public void onChunkLoad(ChunkLoadEvent event) {
		if (!spawnerManager.isEnabled()) {
			return;
		}

		World world = event.getWorld();
		Chunk chunk = event.getChunk();
		for (BlockState blockState : chunk.getTileEntities()) {
			if (blockState instanceof CreatureSpawner spawner) {
				spawnerManager.applySpawnerSettings(world, spawner);
			}
		}
		spawnerManager.refreshChunkSpawnerResources(world, chunk);
	}

	private void sendEmptySpawnerActionbar(Location location, EntityType entityType) {
		World world = location.getWorld();
		if (world == null || !spawnerManager.tryStartEmptyActionbarCooldown(location)) {
			return;
		}
		int radius = spawnerManager.getEmptyActionbarRadius();
		double radiusSquared = radius * radius;
		Component message = plugin.getLangManager().get("spawner.empty-actionbar", Map.of(
				"entity", entityType.name()
		));
		for (Player player : world.getPlayers()) {
			Location playerLocation = player.getLocation();
			if (world.equals(playerLocation.getWorld()) && playerLocation.distanceSquared(location) <= radiusSquared) {
				player.sendActionBar(message);
			}
		}
	}

}
