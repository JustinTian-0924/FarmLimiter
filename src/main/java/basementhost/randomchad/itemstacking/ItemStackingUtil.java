package basementhost.randomchad.itemstacking;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;

public class ItemStackingUtil {

	public boolean canMerge(Item firstItem, Item secondItem) {
		if (firstItem == null || secondItem == null) {
			return false;
		}

		if (firstItem.equals(secondItem)) {
			return false;
		}

		if (!firstItem.isValid() || !secondItem.isValid()) {
			return false;
		}

		ItemStack firstStack = firstItem.getItemStack();
		ItemStack secondStack = secondItem.getItemStack();

		if (firstStack == null || secondStack == null) {
			return false;
		}

		if (firstStack.getType().isAir() || secondStack.getType().isAir()) {
			return false;
		}

		return firstStack.isSimilar(secondStack);
	}

	public void updateDisplayName(Item item, ItemStackingManager manager) {
		if (!manager.isDisplayEnabled()) {
			item.customName(null);
			item.setCustomNameVisible(false);
			return;
		}

		ItemStack stack = item.getItemStack();
		int amount = stack.getAmount();
		int vanillaMaxStackSize = Math.max(1, stack.getMaxStackSize());

		// display as vanilla when below or equal vanilla stack size
		if (amount <= vanillaMaxStackSize) {
			item.customName(null);
			item.setCustomNameVisible(false);
			return;
		}

		String itemName = getSimpleItemName(stack);
		String displayText = manager.getDisplayFormat()
				.replace("{item}", itemName)
				.replace("{amount}", String.valueOf(amount));

		item.customName(Component.text(displayText));
		item.setCustomNameVisible(true);
	}

	private String getSimpleItemName(ItemStack stack) {
		if (stack.hasItemMeta()
				&& stack.getItemMeta() != null
				&& stack.getItemMeta().hasDisplayName()) {
			return stack.getItemMeta().getDisplayName();
		}

		return stack.getType().name().toLowerCase();
	}
}