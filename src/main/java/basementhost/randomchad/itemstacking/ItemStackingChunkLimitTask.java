package basementhost.randomchad.itemstacking;

import basementhost.randomchad.FarmLimiterPlugin;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class ItemStackingChunkLimitTask extends BukkitRunnable {

	private final FarmLimiterPlugin plugin;
	private final ItemStackingManager itemStackingManager;

	public ItemStackingChunkLimitTask(FarmLimiterPlugin plugin) {
		this.plugin = plugin;
		this.itemStackingManager = plugin.getItemStackingManager();
	}

	@Override
	public void run() {
		if (!itemStackingManager.isEnabled()) {
			return;
		}

		if (!itemStackingManager.isChunkLimitEnabled()) {
			return;
		}

		int chunksChecked = 0;
		int maxChunksPerRun = itemStackingManager.getChunkLimitMaxChunksPerRun();

		for (World world : plugin.getServer().getWorlds()) {
			if (itemStackingManager.shouldChunkLimitRespectWorldFilter()
					&& !itemStackingManager.isWorldAllowed(world)) {
				continue;
			}

			for (Chunk chunk : world.getLoadedChunks()) {
				if (chunksChecked >= maxChunksPerRun) {
					return;
				}

				chunksChecked++;
				processChunk(chunk);
			}
		}
	}

	private void processChunk(Chunk chunk) {
		List<Item> items = new ArrayList<>();

		for (Entity entity : chunk.getEntities()) {
			if (!(entity instanceof Item item)) {
				continue;
			}

			if (!item.isValid() || item.isDead()) {
				continue;
			}

			if (item.getItemStack() == null || item.getItemStack().getType().isAir()) {
				continue;
			}

			if (itemStackingManager.shouldChunkLimitRespectItemFilter()
					&& itemStackingManager.shouldIgnoreItemStack(item.getItemStack())) {
				continue;
			}

			items.add(item);
		}

		int maxItemsPerChunk = itemStackingManager.getMaxItemsPerChunk();

		if (items.size() <= maxItemsPerChunk) {
			return;
		}

		sortItemsForRemoval(items);

		int removeAmount = items.size() - maxItemsPerChunk;
		int removed = 0;

		for (Item item : items) {
			if (removed >= removeAmount) {
				break;
			}

			if (!item.isValid() || item.isDead()) {
				continue;
			}

			item.remove();
			removed++;
		}

		if (removed > 0 && itemStackingManager.isChunkLimitDebugEnabled()) {
			plugin.getLogger().info("[ItemStacking] Chunk item limit cleanup removed "
					+ removed
					+ " item entities at world="
					+ chunk.getWorld().getName()
					+ ", chunk="
					+ chunk.getX()
					+ ","
					+ chunk.getZ()
					+ ", before="
					+ items.size()
					+ ", limit="
					+ maxItemsPerChunk);
		}
	}

	private void sortItemsForRemoval(List<Item> items) {
		ItemStackingChunkLimitRemovePolicy policy = itemStackingManager.getChunkLimitRemovePolicy();

		if (policy == ItemStackingChunkLimitRemovePolicy.NEWEST_FIRST) {
			items.sort(Comparator.comparingInt(Entity::getTicksLived));
			return;
		}

		items.sort(Comparator.comparingInt(Entity::getTicksLived).reversed());
	}
}