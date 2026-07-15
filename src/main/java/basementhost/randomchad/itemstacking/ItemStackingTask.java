package basementhost.randomchad.itemstacking;

import basementhost.randomchad.FarmLimiterPlugin;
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

	public ItemStackingTask(FarmLimiterPlugin plugin) {
		this.plugin = plugin;
		this.itemStackingManager = plugin.getItemStackingManager();
	}

	@Override
	public void run() {
		if (!itemStackingManager.isEnabled()) {
			return;
		}

		int mergesThisRun = 0;

		for (World world : plugin.getServer().getWorlds()) {
			if (!itemStackingManager.isWorldAllowed(world)) {
				continue;
			}

			List<Item> items = new ArrayList<>(world.getEntitiesByClass(Item.class));

			for (Item item : items) {
				if (mergesThisRun >= itemStackingManager.getMaxMergesPerRun()) {
					return;
				}

				if (!isProcessable(item)) {
					continue;
				}

				initializeTrackedItemIfNeeded(item);

				if (removeIfExpired(item)) {
					continue;
				}

				mergesThisRun += mergeNearbyItems(item);
				itemStackingUtil.updateDisplayName(item, itemStackingManager);
			}
		}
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

		return !itemStackingManager.isMaterialIgnored(stack.getType());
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

	private int mergeNearbyItems(Item baseItem) {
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

		for (Entity nearbyEntity : baseItem.getNearbyEntities(radius, radius, radius)) {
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

			if (merges >= itemStackingManager.getMaxMergesPerRun()) {
				break;
			}
		}

		return merges;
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