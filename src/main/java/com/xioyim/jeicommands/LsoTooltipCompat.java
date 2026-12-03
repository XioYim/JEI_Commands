package com.xioyim.jeicommands;

import net.minecraft.network.chat.FormattedText;

import com.mojang.datafixers.util.Either;
import net.minecraft.world.inventory.tooltip.TooltipComponent;

import java.util.List;

public class LsoTooltipCompat {

    public static void stripNonHdLines(List<Either<FormattedText, TooltipComponent>> elements) {
        for (int i = elements.size() - 1; i >= 1; i--) {
            Either<FormattedText, TooltipComponent> e = elements.get(i);
            if (e.right().isPresent()) {
                elements.remove(i);
                continue;
            }
            String text = e.left().map(FormattedText::getString).orElse("");
            if (!HdTooltipLines.isOwnedText(text)) {
                elements.remove(i);
            }
        }
    }
}
