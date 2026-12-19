package nz.tate.bankimprovements;

import com.google.gson.Gson;
import com.google.gson.annotations.SerializedName;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Places other than the bank that can hold an item: the tool leprechaun, seed vault, POH
 * costume room and menagerie, the Sepulchre stranger. Bundled with the plugin (storage.json,
 * made from the OSRS wiki by tools/storage_items.py); the plugin never looks anything up.
 */
final class Storage
{
	static final class Place
	{
		String name;
		// "short" in the file; a Java keyword, so it can't be the field's name.
		@SerializedName("short")
		String shortName;
		List<String> items;
	}

	private static final class File
	{
		List<Place> places;
	}

	// Lower-case item name to the first place listed that holds it.
	private final Map<String, Place> byName = new HashMap<>();

	Storage(List<Place> places)
	{
		for (Place place : places)
		{
			for (String item : place.items)
			{
				byName.putIfAbsent(item.toLowerCase(Locale.ROOT), place);
			}
		}
	}

	static Storage load(Gson gson)
	{
		try (InputStream in = Storage.class.getResourceAsStream("storage.json");
			Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8))
		{
			return new Storage(gson.fromJson(reader, File.class).places);
		}
		catch (Exception e)
		{
			throw new IllegalStateException("Couldn't read storage.json", e);
		}
	}

	/**
	 * Where else the item can be kept, or null. Charges or doses written in brackets after the
	 * name ("Watering can(8)", "Compost (3)") don't count, since the wiki lists the item once.
	 */
	Place placeFor(String itemName)
	{
		if (itemName == null)
		{
			return null;
		}
		String name = itemName.toLowerCase(Locale.ROOT).trim();
		Place place = byName.get(name);
		if (place == null)
		{
			String base = name.replaceFirst("\\s*\\(\\d+\\)$", "");
			place = base.equals(name) ? null : byName.get(base);
		}
		return place;
	}

	int size()
	{
		return byName.size();
	}
}
