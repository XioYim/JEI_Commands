package com.xioyim.jeicommands;

import net.minecraft.network.chat.Component;

import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Set;

public class HdTooltipLines {

    private static final Set<Component> OWNED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Set<String> OWNED_TEXT = new HashSet<>();
    private static boolean active;

    public static void reset() {
        OWNED.clear();
        OWNED_TEXT.clear();
        active = false;
    }

    public static void activate() {
        active = true;
    }

    public static boolean isActive() {
        return active;
    }

    public static void own(Component component) {
        OWNED.add(component);
        OWNED_TEXT.add(component.getString());
    }

    public static boolean isOwned(Component component) {
        return OWNED.contains(component);
    }

    public static boolean isOwnedText(String text) {
        return OWNED_TEXT.contains(text);
    }
}
