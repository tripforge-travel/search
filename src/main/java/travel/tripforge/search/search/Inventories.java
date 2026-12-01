package travel.tripforge.search.search;

import travel.tripforge.search.clients.InventoryClient;

/** The three inventory services search fans out to. */
public record Inventories(InventoryClient flights, InventoryClient hotels, InventoryClient cars) {
}
