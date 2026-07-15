package basementhost.randomchad.itemstacking;

import basementhost.randomchad.FarmLimiterPlugin;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;

public class ItemStackingListener implements Listener {

	private final FarmLimiterPlugin plugin;
	private final ItemStackingManager itemStackingManager;
	private final ItemStackingUtil itemStackingUtil = new ItemStackingUtil();

	public ItemStackingListener(FarmLimiterPlugin plugin) {
		this.plugin = plugin;
		this.itemStackingManager = plugin.getItemStackingManager();
	}

	@EventHandler(ignoreCancelled = true)
	public void onItemSpawn(ItemSpawnEvent event) {
		if (!itemStackingManager.isEnabled()) {
			return;
		}

		Item item = event.getEntity();

		if (!itemStackingManager.isWorldAllowed(item.getWorld())) {
			return;
		}

		if (itemStackingManager.isMaterialIgnored(item.getItemStack().getType())) {
			return;
		}

		long now = System.currentTimeMillis();

		item.getPersistentDataContainer().set(
				itemStackingManager.getFirstDropTimeKey(),
				PersistentDataType.LONG,
				now
		);

		item.getPersistentDataContainer().set(
				itemStackingManager.getLastMergeTimeKey(),
				PersistentDataType.LONG,
				now
		);

		if (itemStackingManager.shouldUseCustomDespawn()) {
			item.setUnlimitedLifetime(true);
		}

		itemStackingUtil.updateDisplayName(item, itemStackingManager);

		if (itemStackingManager.isDebugEnabled()) {
			plugin.getLogger().info("[ItemStacking] Tracked spawned item "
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
	}

	@EventHandler(ignoreCancelled = true)
	public void onEntityPickupItem(EntityPickupItemEvent event) {
		if (!itemStackingManager.isEnabled()) {
			return;
		}

		if (!itemStackingManager.shouldSplitOversizedStacksOnPickup()) {
			return;
		}

		Entity entity = event.getEntity();

		if (!(entity instanceof Player player)) {
			return;
		}

		Item item = event.getItem();

		if (!itemStackingManager.isWorldAllowed(item.getWorld())) {
			return;
		}

		ItemStack groundStack = item.getItemStack();

		if (groundStack == null || groundStack.getType().isAir()) {
			return;
		}

		if (itemStackingManager.isMaterialIgnored(groundStack.getType())) {
			return;
		}

		int totalAmount = groundStack.getAmount();
		int vanillaMaxStackSize = Math.max(1, groundStack.getMaxStackSize());

		if (totalAmount <= vanillaMaxStackSize) {
			return;
		}

		event.setCancelled(true);

		int remainingAmount = addSplitStacksToPlayer(player, groundStack, totalAmount, vanillaMaxStackSize);
		int pickedUpAmount = totalAmount - remainingAmount;

		if (pickedUpAmount <= 0) {
			return;
		}

		if (remainingAmount <= 0) {
			item.remove();
		} else {
			groundStack.setAmount(remainingAmount);
			item.setItemStack(groundStack);

			item.getPersistentDataContainer().set(
					itemStackingManager.getLastMergeTimeKey(),
					PersistentDataType.LONG,
					System.currentTimeMillis()
			);

			itemStackingUtil.updateDisplayName(item, itemStackingManager);
		}

		if (itemStackingManager.shouldPlayPickupSound()) {
			player.playSound(
					player.getLocation(),
					Sound.ENTITY_ITEM_PICKUP,
					0.2F,
					1.0F
			);
		}

		if (itemStackingManager.isDebugEnabled()) {
			plugin.getLogger().info("[ItemStacking] Split pickup: "
					+ player.getName()
					+ " picked "
					+ pickedUpAmount
					+ "/"
					+ totalAmount
					+ " "
					+ groundStack.getType().name()
					+ ", remaining="
					+ remainingAmount);
		}
	}

	private int addSplitStacksToPlayer(
			Player player,
			ItemStack originalStack,
			int totalAmount,
			int vanillaMaxStackSize
	) {
		int remainingAmount = totalAmount;

		while (remainingAmount > 0) {
			int amountToAdd = Math.min(vanillaMaxStackSize, remainingAmount);

			ItemStack splitStack = originalStack.clone();
			splitStack.setAmount(amountToAdd);

			HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(splitStack);

			if (leftovers.isEmpty()) {
				remainingAmount -= amountToAdd;
				continue;
			}

			int notAddedAmount = 0;

			for (ItemStack leftoverStack : leftovers.values()) {
				if (leftoverStack != null) {
					notAddedAmount += leftoverStack.getAmount();
				}
			}

			int actuallyAddedAmount = amountToAdd - notAddedAmount;

			if (actuallyAddedAmount <= 0) {
				break;
			}

			remainingAmount -= actuallyAddedAmount;
			break;
		}

		return remainingAmount;
	}

	@EventHandler(ignoreCancelled = true)
	public void onInventoryPickupItem(InventoryPickupItemEvent event) {
		if (!itemStackingManager.isEnabled()) {
			return;
		}

		if (!itemStackingManager.shouldSplitOnInventoryPickup()) {
			return;
		}

		Item item = event.getItem();

		if (!itemStackingManager.isWorldAllowed(item.getWorld())) {
			return;
		}

		ItemStack groundStack = item.getItemStack();

		if (groundStack == null || groundStack.getType().isAir()) {
			return;
		}

		if (itemStackingManager.isMaterialIgnored(groundStack.getType())) {
			return;
		}

		int totalAmount = groundStack.getAmount();
		int vanillaMaxStackSize = Math.max(1, groundStack.getMaxStackSize());

		if (totalAmount <= vanillaMaxStackSize) {
			return;
		}

		event.setCancelled(true);

		Inventory inventory = event.getInventory();
		int remainingAmount = addSplitStacksToInventory(inventory, groundStack, totalAmount, vanillaMaxStackSize);
		int pickedUpAmount = totalAmount - remainingAmount;

		if (pickedUpAmount <= 0) {
			return;
		}

		if (remainingAmount <= 0) {
			item.remove();
		} else {
			groundStack.setAmount(remainingAmount);
			item.setItemStack(groundStack);

			item.getPersistentDataContainer().set(
					itemStackingManager.getLastMergeTimeKey(),
					PersistentDataType.LONG,
					System.currentTimeMillis()
			);

			itemStackingUtil.updateDisplayName(item, itemStackingManager);
		}

		if (itemStackingManager.isDebugEnabled()) {
			plugin.getLogger().info("[ItemStacking] Inventory pickup split: "
					+ groundStack.getType().name()
					+ " picked "
					+ pickedUpAmount
					+ "/"
					+ totalAmount
					+ ", remaining="
					+ remainingAmount);
		}
	}

	private int addSplitStacksToInventory(
			Inventory inventory,
			ItemStack originalStack,
			int totalAmount,
			int vanillaMaxStackSize
	) {
		int remainingAmount = totalAmount;

		while (remainingAmount > 0) {
			int amountToAdd = Math.min(vanillaMaxStackSize, remainingAmount);

			ItemStack splitStack = originalStack.clone();
			splitStack.setAmount(amountToAdd);

			HashMap<Integer, ItemStack> leftovers = inventory.addItem(splitStack);

			if (leftovers.isEmpty()) {
				remainingAmount -= amountToAdd;
				continue;
			}

			int notAddedAmount = 0;

			for (ItemStack leftoverStack : leftovers.values()) {
				if (leftoverStack != null) {
					notAddedAmount += leftoverStack.getAmount();
				}
			}

			int actuallyAddedAmount = amountToAdd - notAddedAmount;

			if (actuallyAddedAmount <= 0) {
				break;
			}

			remainingAmount -= actuallyAddedAmount;
			break;
		}

		return remainingAmount;
	}
}