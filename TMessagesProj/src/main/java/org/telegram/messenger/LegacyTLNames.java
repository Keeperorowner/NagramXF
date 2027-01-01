package org.telegram.messenger;

import org.telegram.tgnet.TLObject;

/** Stable event keys for registered request and update callbacks. */
public final class LegacyTLNames {
    private LegacyTLNames() {
    }

    public static String simpleName(TLObject object) {
        if (object == null) {
            return "";
        }
        Class<?> type = object.getClass();
        String name = type.getSimpleName();
        if (!type.getName().startsWith("org.telegram.tlgen.")) {
            return name;
        }
        return name.startsWith("TLMethod_") ? LegacyTLNameTable.request(name) : LegacyTLNameTable.update(name);
    }
}
