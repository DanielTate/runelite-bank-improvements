package nz.tate.bankimprovements;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import org.junit.Test;

public class StorageTest
{
	private final Storage storage = Storage.load(new Gson());

	@Test
	public void bundledFileLoads()
	{
		assertTrue(storage.size() > 1000);
	}

	@Test
	public void findsPlacesByGameName()
	{
		assertEquals("Leprechaun", storage.placeFor("Rake").name);
		assertEquals("Tools", storage.placeFor("rake").shortName);
		assertEquals("charges in brackets don't count", "Leprechaun", storage.placeFor("Watering can(8)").name);
		assertEquals("Seed vault", storage.placeFor("Ranarr seed").name);
		assertEquals("POH cape rack", storage.placeFor("Attack cape").name);
		assertEquals("Sepulchre stranger", storage.placeFor("Hallowed grapple").name);
		assertNull(storage.placeFor("Abyssal whip"));
		assertNull(storage.placeFor(null));
	}
}
