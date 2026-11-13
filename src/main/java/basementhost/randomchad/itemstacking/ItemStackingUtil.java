package basementhost.randomchad.itemstacking;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Locale;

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

		Component itemName = getSimpleItemName(stack);
		// Preserve the original item's name and colours inside the display format.
		Component displayText = Component.text(manager.getDisplayFormat())
				.replaceText(builder -> builder.matchLiteral("{item}").replacement(itemName))
				.replaceText(builder -> builder.matchLiteral("{amount}").replacement(String.valueOf(amount)));

		item.customName(displayText);
		item.setCustomNameVisible(true);
	}

	private Component getSimpleItemName(ItemStack stack) {
		ItemMeta meta = stack.getItemMeta();
		if (meta != null && meta.hasCustomName()) {
			Component customName = meta.customName();
			if (customName != null) {
				return customName;
			}
		}

		return Component.text(stack.getType().name().toLowerCase(Locale.ROOT));
	}
}
