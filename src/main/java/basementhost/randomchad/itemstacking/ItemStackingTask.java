package basementhost.randomchad.itemstacking;

import basementhost.randomchad.FarmLimiterPlugin;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.List;

public class ItemStackingTask extends BukkitRunnable {

	private final FarmLimiterPlugin plugin;
	private final ItemStackingManager itemStackingManager;
	private final ItemStackingUtil itemStackingUtil = new ItemStackingUtil();
	private final java.util.Map<String, Integer> worldChunkScanCursor = new java.util.HashMap<>();

	public ItemStackingTask(FarmLimiterPlugin plugin) {
		this.plugin = plugin;
		this.itemStackingManager = plugin.getItemStackingManager();
	}

	@Override
	public void run() {
		try {
			runItemStackingTask();
		} catch (Exception exception) {
			plugin.getLogger().warning("[ItemStacking] Task failed: " + exception.getMessage());
			exception.printStackTrace();
		}
	}

	private void runItemStackingTask() {
		if (!itemStackingManager.isEnabled()) {
			return;
		}

		int mergesThisRun = 0;
		int itemsProcessedThisRun = 0;

		for (World world : plugin.getServer().getWorlds()) {
			if (mergesThisRun >= itemStackingManager.getMaxMergesPerRun()) {
				return;
			}

			if (itemsProcessedThisRun >= itemStackingManager.getMaxItemsPerRun()) {
				return;
			}

			if (!itemStackingManager.isWorldAllowed(world)) {
				continue;
			}

			ScanResult result = processWorldByChunks(
					world,
					itemStackingManager.getMaxItemsPerRun() - itemsProcessedThisRun,
					itemStackingManager.getMaxMergesPerRun() - mergesThisRun
			);

			itemsProcessedThisRun += result.itemsProcessed;
			mergesThisRun += result.merges;
		}
	}

	private ScanResult processWorldByChunks(World world, int itemBudget, int mergeBudget) {
		if (itemBudget <= 0 || mergeBudget <= 0) {
			return new ScanResult(0, 0);
		}

		if (!itemStackingManager.shouldUseChunkBatchScan()) {
			return processWorldByEntityScan(world, itemBudget, mergeBudget);
		}

		Chunk[] loadedChunks = world.getLoadedChunks();

		if (loadedChunks.length == 0) {
			worldChunkScanCursor.put(world.getUID().toString(), 0);
			return new ScanResult(0, 0);
		}

		int maxChunksPerRun = Math.min(
				itemStackingManager.getMaxChunksPerWorldPerRun(),
				loadedChunks.length
		);

		String worldKey = world.getUID().toString();

		int currentIndex = worldChunkScanCursor.getOrDefault(worldKey, 0);
		currentIndex = Math.floorMod(currentIndex, loadedChunks.length);

		int processedChunks = 0;
		int itemsProcessed = 0;
		int merges = 0;

		while (processedChunks < maxChunksPerRun
				&& itemsProcessed < itemBudget
				&& merges < mergeBudget) {

			currentIndex = Math.floorMod(currentIndex, loadedChunks.length);

			Chunk chunk = loadedChunks[currentIndex];

			ScanResult chunkResult = processChunk(
					chunk,
					itemBudget - itemsProcessed,
					mergeBudget - merges
			);

			itemsProcessed += chunkResult.itemsProcessed;
			merges += chunkResult.merges;

			processedChunks++;
			currentIndex++;
		}

		worldChunkScanCursor.put(
				worldKey,
				Math.floorMod(currentIndex, loadedChunks.length)
		);

		return new ScanResult(itemsProcessed, merges);
	}



	private ScanResult processWorldByEntityScan(World world, int itemBudget, int mergeBudget) {
		int itemsProcessed = 0;
		int merges = 0;

		List<Item> items = new ArrayList<>(world.getEntitiesByClass(Item.class));

		for (Item item : items) {
			if (itemsProcessed >= itemBudget || merges >= mergeBudget) {
				break;
			}

			itemsProcessed++;

			if (!isProcessable(item)) {
				continue;
			}

			initializeTrackedItemIfNeeded(item);

			if (removeIfExpired(item)) {
				continue;
			}

			if (isTooYoungToMerge(item)) {
				continue;
			}

			merges += mergeNearbyItems(item, mergeBudget - merges);
			itemStackingUtil.updateDisplayName(item, itemStackingManager);
		}

		return new ScanResult(itemsProcessed, merges);
	}

	private ScanResult processChunk(Chunk chunk, int itemBudget, int mergeBudget) {
		int itemsProcessed = 0;
		int merges = 0;

		List<Item> items = new ArrayList<>();

		for (Entity entity : chunk.getEntities()) {
			if (entity instanceof Item item) {
				items.add(item);
			}
		}

		for (Item item : items) {
			if (itemsProcessed >= itemBudget || merges >= mergeBudget) {
				break;
			}

			itemsProcessed++;

			if (!isProcessable(item)) {
				continue;
			}

			initializeTrackedItemIfNeeded(item);

			if (removeIfExpired(item)) {
				continue;
			}

			if (isTooYoungToMerge(item)) {
				continue;
			}

			merges += mergeNearbyItems(item, mergeBudget - merges);
			itemStackingUtil.updateDisplayName(item, itemStackingManager);
		}

		return new ScanResult(itemsProcessed, merges);
	}

	private boolean isTooYoungToMerge(Item item) {
		int minAgeTicks = itemStackingManager.getMinItemAgeTicksBeforeMerge();

		if (minAgeTicks <= 0) {
			return false;
		}

		long now = System.currentTimeMillis();
		long minAgeMillis = minAgeTicks * 50L;

		long firstDropTime = item.getPersistentDataContainer().getOrDefault(
				itemStackingManager.getFirstDropTimeKey(),
				PersistentDataType.LONG,
				now
		);

		return now - firstDropTime < minAgeMillis;
	}

	private boolean isProcessable(Item item) {
		if (item == null || !item.isValid()) {
			return false;
		}

		if (item.isDead()) {
			return false;
		}

		ItemStack stack = item.getItemStack();

		if (stack == null || stack.getType().isAir()) {
			return false;
		}

		return !itemStackingManager.shouldIgnoreItemStack(stack);
	}

	private void initializeTrackedItemIfNeeded(Item item) {
		PersistentDataContainer dataContainer = item.getPersistentDataContainer();
		long now = System.currentTimeMillis();

		if (!dataContainer.has(itemStackingManager.getFirstDropTimeKey(), PersistentDataType.LONG)) {
			dataContainer.set(
					itemStackingManager.getFirstDropTimeKey(),
					PersistentDataType.LONG,
					now
			);
		}

		if (!dataContainer.has(itemStackingManager.getLastMergeTimeKey(), PersistentDataType.LONG)) {
			dataContainer.set(
					itemStackingManager.getLastMergeTimeKey(),
					PersistentDataType.LONG,
					now
			);
		}

		if (itemStackingManager.shouldUseCustomDespawn()) {
			item.setUnlimitedLifetime(true);
		}
	}

	private boolean removeIfExpired(Item item) {
		PersistentDataContainer dataContainer = item.getPersistentDataContainer();
		long now = System.currentTimeMillis();

		long firstDropTime = dataContainer.getOrDefault(
				itemStackingManager.getFirstDropTimeKey(),
				PersistentDataType.LONG,
				now
		);

		long lastMergeTime = dataContainer.getOrDefault(
				itemStackingManager.getLastMergeTimeKey(),
				PersistentDataType.LONG,
				now
		);

		long firstDropAgeMillis = now - firstDropTime;
		long lastMergeAgeMillis = now - lastMergeTime;

		long firstDropMaxAgeMillis = itemStackingManager.getFirstDropMaxAgeSeconds() * 1000L;
		long lastMergeMaxAgeMillis = itemStackingManager.getLastMergeMaxAgeSeconds() * 1000L;

		if (firstDropAgeMillis >= firstDropMaxAgeMillis || lastMergeAgeMillis >= lastMergeMaxAgeMillis) {
			if (itemStackingManager.isDebugEnabled()) {
				plugin.getLogger().info("[ItemStacking] Removed expired item "
						+ item.getItemStack().getType().name()
						+ " x "
						+ item.getItemStack().getAmount()
						+ " at "
						+ item.getWorld().getName()
						+ " "
						+ item.getLocation().getBlockX()
						+ ","
						+ item.getLocation().getBlockY()
						+ ","
						+ item.getLocation().getBlockZ());
			}

			item.remove();
			return true;
		}

		return false;
	}

	private int mergeNearbyItems(Item baseItem, int mergeBudgetRemaining) {
		if (!isProcessable(baseItem)) {
			return 0;
		}

		ItemStack baseStack = baseItem.getItemStack();
		int maxStackAmount = itemStackingManager.getMaxStackAmount();

		if (baseStack.getAmount() >= maxStackAmount) {
			return 0;
		}

		double radius = itemStackingManager.getMergeRadiusBlocks();
		int merges = 0;
		int nearbyChecks = 0;
		int maxNearbyChecks = itemStackingManager.getMaxNearbyChecksPerItem();

		for (Entity nearbyEntity : baseItem.getNearbyEntities(radius, radius, radius)) {
			if (nearbyChecks >= maxNearbyChecks) {
				break;
			}

			nearbyChecks++;

			if (merges >= mergeBudgetRemaining) {
				break;
			}

			if (!(nearbyEntity instanceof Item nearbyItem)) {
				continue;
			}

			if (!isProcessable(nearbyItem)) {
				continue;
			}

			if (!itemStackingUtil.canMerge(baseItem, nearbyItem)) {
				continue;
			}

			int beforeBaseAmount = baseStack.getAmount();

			if (!mergeIntoBaseItem(baseItem, nearbyItem)) {
				continue;
			}

			baseStack = baseItem.getItemStack();

			if (baseStack.getAmount() != beforeBaseAmount) {
				merges++;
			}

			if (baseStack.getAmount() >= maxStackAmount) {
				break;
			}
		}

		return merges;
	}

	private static class ScanResult {
		private final int itemsProcessed;
		private final int merges;
		private ScanResult(int itemsProcessed, int merges) {
			this.itemsProcessed = itemsProcessed;
			this.merges = merges;
		}
	}

	private boolean mergeIntoBaseItem(Item baseItem, Item sourceItem) {
		ItemStack baseStack = baseItem.getItemStack();
		ItemStack sourceStack = sourceItem.getItemStack();

		int maxStackAmount = itemStackingManager.getMaxStackAmount();

		int baseAmount = baseStack.getAmount();
		int sourceAmount = sourceStack.getAmount();

		if (baseAmount >= maxStackAmount || sourceAmount <= 0) {
			return false;
		}

		int availableSpace = maxStackAmount - baseAmount;
		int amountToMove = Math.min(availableSpace, sourceAmount);

		if (amountToMove <= 0) {
			return false;
		}

		long now = System.currentTimeMillis();

		long baseFirstDropTime = getFirstDropTime(baseItem, now);
		long sourceFirstDropTime = getFirstDropTime(sourceItem, now);
		long mergedFirstDropTime = Math.min(baseFirstDropTime, sourceFirstDropTime);

		baseStack.setAmount(baseAmount + amountToMove);
		baseItem.setItemStack(baseStack);

		baseItem.getPersistentDataContainer().set(
				itemStackingManager.getFirstDropTimeKey(),
				PersistentDataType.LONG,
				mergedFirstDropTime
		);

		baseItem.getPersistentDataContainer().set(
				itemStackingManager.getLastMergeTimeKey(),
				PersistentDataType.LONG,
				now
		);

		if (sourceAmount <= amountToMove) {
			sourceItem.remove();
		} else {
			sourceStack.setAmount(sourceAmount - amountToMove);
			sourceItem.setItemStack(sourceStack);

			sourceItem.getPersistentDataContainer().set(
					itemStackingManager.getFirstDropTimeKey(),
					PersistentDataType.LONG,
					sourceFirstDropTime
			);

			sourceItem.getPersistentDataContainer().set(
					itemStackingManager.getLastMergeTimeKey(),
					PersistentDataType.LONG,
					now
			);

			itemStackingUtil.updateDisplayName(sourceItem, itemStackingManager);
		}

		itemStackingUtil.updateDisplayName(baseItem, itemStackingManager);

		if (itemStackingManager.isDebugEnabled()) {
			plugin.getLogger().info("[ItemStacking] Merged "
					+ amountToMove
					+ " "
					+ baseStack.getType().name()
					+ " into stack. New amount="
					+ baseStack.getAmount());
		}

		return true;
	}

	private long getFirstDropTime(Item item, long fallback) {
		return item.getPersistentDataContainer().getOrDefault(
				itemStackingManager.getFirstDropTimeKey(),
				PersistentDataType.LONG,
				fallback
		);
	}
}