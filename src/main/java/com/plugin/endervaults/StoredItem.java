package com.plugin.endervaults;

import java.util.Arrays;

/** One serialized item. Kept as bytes so an unreadable item never affects the others. */
final class StoredItem {

    final int slot;
    final byte[] data;

    StoredItem(int slot, byte[] data) {
        this.slot = slot;
        this.data = data;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof StoredItem && ((StoredItem) o).slot == slot && Arrays.equals(((StoredItem) o).data, data);
    }

    @Override
    public int hashCode() {
        return 31 * slot + Arrays.hashCode(data);
    }
}
