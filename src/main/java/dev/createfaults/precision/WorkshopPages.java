package dev.createfaults.precision;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.network.chat.Component;
import java.util.stream.IntStream;

final class WorkshopPages {
    private WorkshopPages() {}
    static void open() {
        var pages = IntStream.rangeClosed(1, 8)
            .mapToObj(i -> (Component)Component.translatable("create_faults.manual." + i))
            .toList();
        Minecraft.getInstance().setScreen(new BookViewScreen(new BookViewScreen.BookAccess(pages)));
    }
}
