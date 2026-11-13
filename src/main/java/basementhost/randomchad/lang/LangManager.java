package basementhost.randomchad.lang;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Map;

public class LangManager {

	private static final LegacyComponentSerializer LEGACY_SERIALIZER = LegacyComponentSerializer.legacyAmpersand();

	private final JavaPlugin plugin;

	private YamlConfiguration messages;

	public LangManager(JavaPlugin plugin) {
		this.plugin = plugin;
	}

	public void load() {
		saveDefaultLanguageFile("en_us.yml");
		saveDefaultLanguageFile("zh_cn.yml");

		String language = plugin.getConfig().getString("language", "en_us").toLowerCase();
		File langFile = new File(plugin.getDataFolder(), "lang/" + language + ".yml");

		if (!langFile.exists()) {
			plugin.getLogger().warning("Language file not found: " + language + ".yml, using en_us.yml instead.");
			langFile = new File(plugin.getDataFolder(), "lang/en_us.yml");
		}

		messages = YamlConfiguration.loadConfiguration(langFile);
	}

	private void saveDefaultLanguageFile(String fileName) {
		File langFolder = new File(plugin.getDataFolder(), "lang");

		if (!langFolder.exists()) {
			langFolder.mkdirs();
		}

		File langFile = new File(langFolder, fileName);

		if (!langFile.exists()) {
			plugin.saveResource("lang/" + fileName, false);
		}
	}

	public Component get(String path) {
		String message = messages.getString(path, path);
		String prefix = messages.getString("prefix", "");

		if (!path.equals("prefix")) {
			message = prefix + message;
		}

		return color(message);
	}

	public Component getRaw(String path) {
		return color(messages.getString(path, path));
	}

	public Component get(String path, String placeholder, Object value) {
		return replacePlaceholder(get(path), placeholder, value);
	}

	public Component get(String path, String placeholder1, Object value1, String placeholder2, Object value2) {
		Component message = replacePlaceholder(get(path), placeholder1, value1);
		return replacePlaceholder(message, placeholder2, value2);
	}

	private Component color(String message) {
		// Keep existing & and section-sign colour codes in language files.
		return LEGACY_SERIALIZER.deserialize(message.replace('\u00a7', '&'));
	}

	public Component get(String path, Map<String, Object> placeholders) {
		Component message = get(path);

		for (Map.Entry<String, Object> entry : placeholders.entrySet()) {
			message = replacePlaceholder(message, entry.getKey(), entry.getValue());
		}

		return message;
	}

	private Component replacePlaceholder(Component message, String placeholder, Object value) {
		// Insert values as plain text so they cannot change the message's formatting.
		return message.replaceText(builder -> builder
				.matchLiteral("{" + placeholder + "}")
				.replacement(Component.text(String.valueOf(value))));
	}
}
