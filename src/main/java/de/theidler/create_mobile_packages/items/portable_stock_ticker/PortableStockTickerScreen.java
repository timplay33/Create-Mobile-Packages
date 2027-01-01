package de.theidler.create_mobile_packages.items.portable_stock_ticker;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.content.logistics.AddressEditBox;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.factoryBoard.FactoryPanelScreen;
import com.simibubi.create.content.logistics.filter.FilterItemStack;
import com.simibubi.create.content.logistics.stockTicker.CraftableBigItemStack;
import com.simibubi.create.content.logistics.stockTicker.PackageOrder;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts;
import com.simibubi.create.content.logistics.stockTicker.StockKeeperRequestScreen;
import com.simibubi.create.content.trains.station.NoShadowFontWrapper;
import com.simibubi.create.foundation.gui.AllGuiTextures;
import com.simibubi.create.foundation.gui.AllIcons;
import com.simibubi.create.foundation.gui.menu.AbstractSimiContainerScreen;
import com.simibubi.create.foundation.gui.widget.IconButton;
import com.simibubi.create.foundation.gui.widget.ScrollInput;
import com.simibubi.create.foundation.utility.CreateLang;
import com.simibubi.create.infrastructure.config.AllConfigs;
import de.theidler.create_mobile_packages.CreateMobilePackages;
import de.theidler.create_mobile_packages.compat.Mods;
import de.theidler.create_mobile_packages.compat.fluidlogistics.CFLBridge;
import de.theidler.create_mobile_packages.compat.fluidlogistics.CFLClientBridge;
import de.theidler.create_mobile_packages.compat.jei.CMPJEI;
import de.theidler.create_mobile_packages.items.portable_stock_ticker.trash_menu.OpenTrashMenuPacket;
import net.createmod.catnip.animation.LerpedFloat;
import net.createmod.catnip.data.Couple;
import net.createmod.catnip.data.Pair;
import net.createmod.catnip.gui.UIRenderHelper;
import net.createmod.catnip.gui.element.GuiGameElement;
import net.createmod.catnip.platform.CatnipServices;
import net.createmod.catnip.theme.Color;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;
import org.apache.commons.lang3.mutable.MutableBoolean;
import org.apache.commons.lang3.mutable.MutableInt;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.glfw.GLFW;
import ru.zznty.create_factory_abstractions.api.generic.crafting.OrderProvider;
import ru.zznty.create_factory_abstractions.api.generic.crafting.RecipeRequestHelper;
import ru.zznty.create_factory_abstractions.api.generic.search.CategoriesProvider;
import ru.zznty.create_factory_abstractions.api.generic.search.GenericSearch;
import ru.zznty.create_factory_abstractions.api.generic.stack.GenericStack;
import ru.zznty.create_factory_abstractions.generic.impl.GenericContentExtender;
import ru.zznty.create_factory_abstractions.generic.support.BigGenericStack;
import ru.zznty.create_factory_abstractions.generic.support.CraftableGenericStack;
import ru.zznty.create_factory_abstractions.generic.support.GenericInventorySummary;
import ru.zznty.create_factory_abstractions.generic.support.GenericOrder;

import javax.annotation.Nullable;
import java.util.*;

public class PortableStockTickerScreen extends AbstractSimiContainerScreen<PortableStockTickerMenu>
        implements OrderProvider, CategoriesProvider {

    private static final AllGuiTextures HEADER = AllGuiTextures.STOCK_KEEPER_REQUEST_HEADER;
    private static final AllGuiTextures BODY = AllGuiTextures.STOCK_KEEPER_REQUEST_BODY;
    private static final AllGuiTextures FOOTER = AllGuiTextures.STOCK_KEEPER_REQUEST_FOOTER;
    public static final int MAX_REPORTED_STACK_AMOUNT = 1000;

    public IconButton trashMenuButton;

    public LerpedFloat itemScroll;

    final int cols = 9;
    final int rowHeight = 20;
    final int colWidth = 20;
    final Couple<Integer> noneHovered = Couple.create(-1, -1);
    int itemsX;
    int itemsY;
    int orderY;
    int windowWidth;
    int windowHeight;

    public EditBox searchBox;
    public AddressEditBox addressBox;
    private String lastSyncedAddress = "";

    int emptyTicks = 0;
    int successTicks = 0;

    Inventory playerInventory;
    public List<List<BigGenericStack>> currentItemSource;
    public List<List<BigGenericStack>> displayedItems;
    public List<GenericSearch.CategoryEntry> categories;
    public List<BigGenericStack> itemsToOrder;
    public List<CraftableGenericStack> recipesToOrder;
    private boolean scrollHandleActive;
    private GenericInventorySummary forcedEntries;
    private final Set<Integer> hiddenCategories;

    public boolean refreshSearchNextTick;
    public boolean moveToTopNextTick;
    private List<Rect2i> extraAreas = Collections.emptyList();
    private List<GenericStack> lastSeenStacks = null;
    private List<GenericStack> lastSeenStacksRef;
    private List<ItemStack> cachedFiltersSource;
    private List<FilterItemStack> cachedFilters;
    private GenericInventorySummary cachedSummary = null;
    private final ThreadLocal<Integer> orderForStackCallCount = ThreadLocal.withInitial(() -> 0);

    public PortableStockTickerScreen(PortableStockTickerMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        displayedItems = new ArrayList<>();
        itemsToOrder = new ArrayList<>();
        recipesToOrder = new ArrayList<>();
        categories = new ArrayList<>();
        itemScroll = LerpedFloat.linear()
                .startWithValue(0);
        menu.screenReference = this;
        forcedEntries = GenericInventorySummary.empty();
        this.playerInventory = playerInventory;
        hiddenCategories = new HashSet<>(
                menu.portableStockTicker.hiddenCategoriesByPlayer.getOrDefault(menu.player.getUUID(), List.of()));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        orderForStackCallCount.set(0);
        addressBox.tick();

        // Sync address to server if it has changed
        String currentAddress = addressBox.getValue();
        if (!currentAddress.equals(lastSyncedAddress)) {
            lastSyncedAddress = currentAddress;
            CatnipServices.NETWORK.sendToServer(new SavePortableStockTickerAddressPacket(currentAddress));
        }
        
        ClientScreenStorage.tick();

        if (forcedEntries != null && !forcedEntries.isEmpty()) {
            GenericInventorySummary summary = GenericInventorySummary.empty();
            for (List<BigGenericStack> stackList : displayedItems) {
                for (BigGenericStack stack : stackList) {
                    summary.add(stack.get());
                }
            }
            for (GenericStack stack : forcedEntries.get()) {
                int limitedAmount = -stack.amount() - 1;
                int actualAmount = summary.getCountOf(stack.key());
                if (actualAmount <= limitedAmount)
                    forcedEntries.erase(stack.key());
            }
        }

        boolean allEmpty = displayedItems.isEmpty();
        if (allEmpty)
            emptyTicks++;
        else
            emptyTicks = 0;

        if (successTicks > 0 && itemsToOrder.isEmpty())
            successTicks++;
        else
            successTicks = 0;

        // Compare by reference: lastSeenStacks is sorted in place, so equals() against the
        // unsorted server list never matches. receiveChunk() assigns a new list per update.
        if (ClientScreenStorage.stacks != lastSeenStacksRef || lastSeenStacks == null) {
            lastSeenStacksRef = ClientScreenStorage.stacks;
            lastSeenStacks = ClientScreenStorage.stacks == null
                    ? new ArrayList<>()
                    : new ArrayList<>(ClientScreenStorage.stacks);
            sortAndCategorize(lastSeenStacks);
            refreshSearchResults(false);
            // revalidateOrders();
        }

        if (refreshSearchNextTick) {
            refreshSearchNextTick = false;
            refreshSearchResults(moveToTopNextTick);
        }

        itemScroll.tickChaser();

        if (Math.abs(itemScroll.getValue() - itemScroll.getChaseTarget()) < 1 / 16f)
            itemScroll.setValue(itemScroll.getChaseTarget());
    }

    @Override
    public void onClose() {
        // Save the address one final time when closing (send to server)
        String currentAddress = addressBox.getValue();
        if (!currentAddress.equals(lastSyncedAddress)) {
            CatnipServices.NETWORK.sendToServer(new SavePortableStockTickerAddressPacket(currentAddress));
        }
        super.onClose();
    }

    private void sortAndCategorize(List<GenericStack> stacks) {
        // Sort first (O(N log N))
        stacks.sort(Comparator.comparingInt((GenericStack bigStack) -> -bigStack.amount()));

        // Categorize in one pass (O(N))
        currentItemSource = convertToCategoryList(stacks);
        cachedSummary = null;
    }

    private List<List<BigGenericStack>> convertToCategoryList(List<GenericStack> stacks) {
        List<List<BigGenericStack>> output = new ArrayList<>();
        // Parse category filters once; the categories list is only ever replaced, not mutated
        List<ItemStack> categoryStacks = menu.portableStockTicker.categories;
        if (cachedFilters == null || cachedFiltersSource != categoryStacks) {
            cachedFilters = new ArrayList<>();
            for (ItemStack filter : categoryStacks)
                cachedFilters.add(filter.isEmpty() ? null : FilterItemStack.of(filter));
            cachedFiltersSource = categoryStacks;
        }
        List<FilterItemStack> filters = cachedFilters;

        for (int i = 0; i < filters.size(); i++)
            output.add(new ArrayList<>());

        List<BigGenericStack> unsorted = new ArrayList<>();
        output.add(unsorted);

        Level level = playerInventory.player.level();
        for (GenericStack stack : stacks) {
            BigGenericStack bigStack = BigGenericStack.of(stack);
            ItemStack itemStack = bigStack.asStack().stack;
            boolean matched = false;

            for (int i = 0; i < filters.size(); i++) {
                FilterItemStack filter = filters.get(i);
                if (filter != null && filter.test(level, itemStack)) {
                    output.get(i).add(bigStack);
                    matched = true;
                    break;
                }
            }

            if (!matched) {
                unsorted.add(bigStack);
            }
        }
        return output;
    }

    private void refreshSearchResults(boolean scrollBackUp) {
        if (scrollBackUp)
            itemScroll.startWithValue(0);

        GenericSearch.SearchResult result = GenericSearch.search(this, searchBox.getValue(), rowHeight, cols);

        categories = result.categories();
        displayedItems = result.displayedItems();

        // updateCraftableAmounts();
    }

    @Override
    protected void init() {
        int appropriateHeight = Minecraft.getInstance()
                .getWindow()
                .getGuiScaledHeight() - 10;
        appropriateHeight -= Mth.positiveModulo(appropriateHeight - HEADER.getHeight() - FOOTER.getHeight(),
                BODY.getHeight());
        appropriateHeight = Math.min(appropriateHeight,
                HEADER.getHeight() + FOOTER.getHeight() + BODY.getHeight() * 17);

        setWindowSize(windowWidth = 226, windowHeight = appropriateHeight);
        this.imageWidth = windowWidth;
        this.imageHeight = windowHeight;
        super.init();
        clearWidgets();

        int x = getGuiLeft();
        int y = getGuiTop();

        itemsX = x + (windowWidth - cols * colWidth) / 2 + 1;
        itemsY = y + 33;
        orderY = y + windowHeight - 72;

        MutableComponent searchLabel = CreateLang.translateDirect("gui.stock_keeper.search_items");
        searchBox = new EditBox(new NoShadowFontWrapper(font), x + 71, y + 22, 100, 9, searchLabel);
        searchBox.setMaxLength(50);
        searchBox.setBordered(false);
        searchBox.setTextColor(0x4A2D31);
        addWidget(searchBox);

        boolean initial = addressBox == null;
        // Load address directly from the ItemStack to ensure it persists across world reloads
        ItemStack pstStack = PortableStockTicker.find(playerInventory);
        String previouslyUsedAddress = "";
        if (pstStack != null && pstStack.getItem() instanceof PortableStockTicker pst) {
            String loadedAddress = pst.loadAddressFromStack(pstStack);
            previouslyUsedAddress = loadedAddress != null ? loadedAddress : "";
        }
        // Fall back to the in-memory address if nothing was loaded from stack
        if (previouslyUsedAddress.isEmpty() && !initial) {
            previouslyUsedAddress = addressBox.getValue();
        }
        // If still empty, use the item's previouslyUsedAddress field as last resort
        if (previouslyUsedAddress.isEmpty()) {
            previouslyUsedAddress = menu.portableStockTicker.previouslyUsedAddress != null ?
                    menu.portableStockTicker.previouslyUsedAddress : "";
        }
        addressBox = new AddressEditBox(this, new NoShadowFontWrapper(font), x + 27, y + windowHeight - 36, 92, 10,
                true, "@" + this.playerInventory.player.getName().getString());
        addressBox.setTextColor(0x714A40);
        addressBox.setValue(previouslyUsedAddress);
        lastSyncedAddress = previouslyUsedAddress;
        addRenderableWidget(addressBox);
        ClientScreenStorage.manualUpdate();

        extraAreas = new ArrayList<>();

        if (initial) {
            playUiSound(SoundEvents.WOOD_HIT, 0.5f, 1.5f);
            playUiSound(SoundEvents.BOOK_PAGE_TURN, 1, 1);
            syncRecipeViewers();
        }

        trashMenuButton = new IconButton(x - 10, y + 25, AllIcons.I_TRASH);
        trashMenuButton.withCallback(() -> CatnipServices.NETWORK.sendToServer(OpenTrashMenuPacket.INSTANCE));
        addRenderableWidget(trashMenuButton);
    }

    private Couple<Integer> getHoveredSlot(int x, int y) {
        x += 1;
        if (x < itemsX || x >= itemsX + cols * colWidth)
            return noneHovered;

        // Ordered item is hovered
        if (y >= orderY && y < orderY + rowHeight) {
            int col = (x - itemsX) / colWidth;
            if (itemsToOrder.size() <= col || col < 0)
                return noneHovered;
            return Couple.create(-1, col);
        }

        // Ordered recipe is hovered
        if (y >= orderY - 31 && y < orderY - 31 + rowHeight) {
            int jeiX = getGuiLeft() + (windowWidth - colWidth * recipesToOrder.size()) / 2 + 1;
            int col = Mth.floorDiv(x - jeiX, colWidth);
            if (recipesToOrder.size() > col && col >= 0)
                return Couple.create(-2, col);
        }

        if (y < getGuiTop() + 16 || y > getGuiTop() + windowHeight - 80)
            return noneHovered;
        if (!itemScroll.settled())
            return noneHovered;

        int localY = y - itemsY;

        for (int categoryIndex = 0; categoryIndex < displayedItems.size(); categoryIndex++) {
            GenericSearch.CategoryEntry entry = categories.isEmpty()
                    ? new GenericSearch.CategoryEntry(0, "", new MutableInt(),
                            new MutableBoolean())
                    : categories.get(categoryIndex);
            if (entry.hidden().isTrue())
                continue;

            int row = Mth.floor(
                    (localY - (categories.isEmpty() ? 4 : rowHeight) - entry.y().intValue()) / (float) rowHeight
                            + itemScroll.getChaseTarget());

            int col = (x - itemsX) / colWidth;
            int slot = row * cols + col;

            if (slot < 0)
                return noneHovered;
            if (displayedItems.get(categoryIndex)
                    .size() <= slot)
                continue;

            return Couple.create(categoryIndex, slot);
        }

        return noneHovered;
    }

    @Override
    protected void renderBg(@NotNull GuiGraphics pGuiGraphics, float partialTicks, int mouseX, int mouseY) {
        if (minecraft != null && this != minecraft.screen)
            return; // stencil buffer does not cooperate with ponders gui fade out

        PoseStack ms = pGuiGraphics.pose();

        ms.pushPose();

        float currentScroll = itemScroll.getValue(partialTicks);
        Couple<Integer> hoveredSlot = getHoveredSlot(mouseX, mouseY);

        int x = getGuiLeft();
        int y = getGuiTop();

        // BG
        HEADER.render(pGuiGraphics, x - 15, y);
        y += HEADER.getHeight();
        for (int i = 0; i < (windowHeight - HEADER.getHeight() - FOOTER.getHeight()) / BODY.getHeight(); i++) {
            BODY.render(pGuiGraphics, x - 15, y);
            y += BODY.getHeight();
        }
        FOOTER.render(pGuiGraphics, x - 15, y);
        y = getGuiTop();

        // Render text input hints
        if (addressBox.getValue()
                .isBlank() && !addressBox.isFocused()) {
            pGuiGraphics.drawString(Minecraft.getInstance().font,
                    CreateLang.translate("gui.stock_keeper.package_address")
                            .style(ChatFormatting.ITALIC)
                            .component(),
                    addressBox.getX(), addressBox.getY(), 0xff_CDBCA8, false);
        }

        // Render PortableStockTicker Item
        ms.pushPose();
        ms.translate(x - 50, y + windowHeight - 70, -100);
        ms.scale(3.5f, 3.5f, 3.5f);
        ItemStack pstStack = PortableStockTicker.find(playerInventory);
        PortableStockTicker pst = pstStack != null ? (PortableStockTicker) pstStack.getItem() : null;
        if (pst != null) {
            GuiGameElement.of(pst)
                    .render(pGuiGraphics);
        }
        ms.popPose();

        // Render ordered items
        for (int index = 0; index < cols; index++) {
            if (itemsToOrder.size() <= index)
                break;

            BigGenericStack entry = itemsToOrder.get(index);
            boolean isStackHovered = index == hoveredSlot.getSecond() && hoveredSlot.getFirst() == -1;

            ms.pushPose();
            ms.translate(itemsX + index * colWidth, orderY, 0);
            renderItemEntry(pGuiGraphics, 1, entry, isStackHovered, true);
            ms.popPose();
        }

        if (itemsToOrder.size() > 9) {
            pGuiGraphics.drawString(font, Component.literal("[+" + (itemsToOrder.size() - 9) + "]"),
                    x + windowWidth - 40,
                    orderY + 21, 0xF8F8EC);
        }

        boolean justSent = itemsToOrder.isEmpty() && successTicks > 0;
        if (isConfirmHovered(mouseX, mouseY) && !justSent)
            AllGuiTextures.STOCK_KEEPER_REQUEST_SEND_HOVER.render(pGuiGraphics, x + windowWidth - 81,
                    y + windowHeight - 41);

        MutableComponent headerTitle = Component.translatable(
                "item.create_mobile_packages.portable_stock_ticker.screen_title");
        pGuiGraphics.drawString(font, headerTitle, x + windowWidth / 2 - font.width(headerTitle) / 2, y + 4, 0x714A40,
                false);
        MutableComponent component = CreateLang.translate("gui.stock_keeper.send")
                .component();

        if (justSent) {
            float alpha = Mth.clamp((successTicks + partialTicks - 5f) / 5f, 0f, 1f);
            ms.pushPose();
            ms.translate(alpha * alpha * 50, 0, 0);
            if (successTicks < 10)
                pGuiGraphics.drawString(font, component, x + windowWidth - 42 - font.width(component) / 2,
                        y + windowHeight - 35, new Color(0x252525).setAlpha(1 - alpha * alpha)
                                .getRGB(),
                        false);
            ms.popPose();

        } else {
            pGuiGraphics.drawString(font, component, x + windowWidth - 42 - font.width(component) / 2,
                    y + windowHeight - 35, 0x252525, false);
        }

        // Request just sent
        if (justSent) {
            Component msg = CreateLang.translateDirect("gui.stock_keeper.request_sent");
            float alpha = Mth.clamp((successTicks + partialTicks - 10f) / 5f, 0f, 1f);
            int msgX = x + windowWidth / 2 - (font.width(msg) + 10) / 2;
            int msgY = orderY + 5;
            if (alpha > 0) {
                int c3 = new Color(0x8C5D4B).setAlpha(alpha)
                        .getRGB();
                int w = font.width(msg) + 14;
                AllGuiTextures.STOCK_KEEPER_REQUEST_BANNER_L.render(pGuiGraphics, msgX - 8, msgY - 4);
                UIRenderHelper.drawStretched(pGuiGraphics, msgX, msgY - 4, w, 16, 0,
                        AllGuiTextures.STOCK_KEEPER_REQUEST_BANNER_M);
                AllGuiTextures.STOCK_KEEPER_REQUEST_BANNER_R.render(pGuiGraphics, msgX + font.width(msg) + 10,
                        msgY - 4);
                pGuiGraphics.drawString(font, msg, msgX + 5, msgY, c3, false);
            }
        }

        int itemWindowX = x + 21;
        int itemWindowX2 = itemWindowX + 184;
        int itemWindowY = y + 17;
        int itemWindowY2 = y + windowHeight - 80;

        pGuiGraphics.enableScissor(itemWindowX - 5, itemWindowY, itemWindowX2 + 10, itemWindowY2);

        ms.pushPose();
        ms.translate(0, -currentScroll * rowHeight, 0);

        // BG
        for (int sliceY = -2; sliceY < getMaxScroll() * rowHeight + windowHeight
                - 72; sliceY += AllGuiTextures.STOCK_KEEPER_REQUEST_BG.getHeight()) {
            if (sliceY - currentScroll * rowHeight < -20)
                continue;
            if (sliceY - currentScroll * rowHeight > windowHeight - 72)
                continue;
            AllGuiTextures.STOCK_KEEPER_REQUEST_BG.render(pGuiGraphics, x + 22, y + sliceY + 18);
        }

        // Search bar
        AllGuiTextures.STOCK_KEEPER_REQUEST_SEARCH.render(pGuiGraphics, x + 42, searchBox.getY() - 5);
        searchBox.render(pGuiGraphics, mouseX, mouseY, partialTicks);
        if (searchBox.getValue()
                .isBlank() && !searchBox.isFocused())
            pGuiGraphics.drawString(font, searchBox.getMessage(),
                    x + windowWidth / 2 - font.width(searchBox.getMessage()) / 2, searchBox.getY(),
                    0xff4A2D31, false);

        // Something isnt right
        boolean allEmpty = displayedItems.isEmpty();
        if (allEmpty) {
            Component msg = getTroubleshootingMessage();
            float alpha = Mth.clamp((emptyTicks - 10f) / 5f, 0f, 1f);
            if (alpha > 0) {
                List<FormattedCharSequence> split = font.split(msg, 160);
                for (int i = 0; i < split.size(); i++) {
                    FormattedCharSequence sequence = split.get(i);
                    int lineWidth = font.width(sequence);
                    pGuiGraphics.drawString(font, sequence, x + windowWidth / 2 - lineWidth / 2 + 1,
                            itemsY + 20 + 1 + i * (font.lineHeight + 1),
                            new Color(0x4A2D31).setAlpha(alpha)
                                    .getRGB(),
                            false);
                    pGuiGraphics.drawString(font, sequence, x + windowWidth / 2 - lineWidth / 2,
                            itemsY + 20 + i * (font.lineHeight + 1), new Color(0xF8F8EC).setAlpha(alpha)
                                    .getRGB(),
                            false);
                }
            }
        }

        // Items
        for (int categoryIndex = 0; categoryIndex < displayedItems.size(); categoryIndex++) {
            List<BigGenericStack> category = displayedItems.get(categoryIndex);
            GenericSearch.CategoryEntry categoryEntry = categories.isEmpty() ? null : categories.get(categoryIndex);
            int categoryY = categories.isEmpty() ? 0 : categoryEntry.y().intValue();
            if (category.isEmpty())
                continue;

            if (!categories.isEmpty()) {
                (categoryEntry.hidden().isTrue() ? AllGuiTextures.STOCK_KEEPER_CATEGORY_HIDDEN
                        : AllGuiTextures.STOCK_KEEPER_CATEGORY_SHOWN).render(pGuiGraphics,
                                itemsX,
                                itemsY + categoryY + 6);
                pGuiGraphics.drawString(font, categoryEntry.name(), itemsX + 10, itemsY + categoryY + 8, 0x4A2D31,
                        false);
                pGuiGraphics.drawString(font, categoryEntry.name(), itemsX + 9, itemsY + categoryY + 7, 0xF8F8EC,
                        false);
                if (categoryEntry.hidden().isTrue())
                    continue;
            }

            for (int index = 0; index < category.size(); index++) {
                int pY = itemsY + categoryY + (categories.isEmpty() ? 4 : rowHeight) + (index / cols) * rowHeight;
                float cullY = pY - currentScroll * rowHeight;

                if (cullY < y)
                    continue;
                if (cullY > y + windowHeight - 72)
                    break;

                boolean isStackHovered = index == hoveredSlot.getSecond() && categoryIndex == hoveredSlot.getFirst();
                BigGenericStack entry = category.get(index);

                ms.pushPose();
                ms.translate(itemsX + (index % cols) * colWidth, pY, 0);
                renderItemEntry(pGuiGraphics, 1, entry, isStackHovered, false);
                ms.popPose();
            }
        }

        ms.popPose();
        pGuiGraphics.disableScissor();

        // Scroll bar
        int windowH = windowHeight - 92;
        int totalH = getMaxScroll() * rowHeight + windowH;
        int barSize = Math.max(5, Mth.floor((float) windowH / totalH * (windowH - 2)));
        if (barSize < windowH - 2) {
            int barX = itemsX + cols * colWidth;
            int barY = y + 15;
            ms.pushPose();
            ms.translate(0, (currentScroll * rowHeight) / totalH * (windowH - 2), 0);
            AllGuiTextures pad = AllGuiTextures.STOCK_KEEPER_REQUEST_SCROLL_PAD;
            pGuiGraphics.blit(pad.location, barX, barY, pad.getWidth(), barSize, pad.getStartX(), pad.getStartY(),
                    pad.getWidth(), pad.getHeight(), 256, 256);
            AllGuiTextures.STOCK_KEEPER_REQUEST_SCROLL_TOP.render(pGuiGraphics, barX, barY);
            if (barSize > 16)
                AllGuiTextures.STOCK_KEEPER_REQUEST_SCROLL_MID.render(pGuiGraphics, barX, barY + barSize / 2 - 4);
            AllGuiTextures.STOCK_KEEPER_REQUEST_SCROLL_BOT.render(pGuiGraphics, barX, barY + barSize - 5);
            ms.popPose();
        }

        // Render JEI imported
        if (!recipesToOrder.isEmpty()) {
            int jeiX = x + (windowWidth - colWidth * recipesToOrder.size()) / 2 + 1;
            int jeiY = orderY - 31;
            ms.pushPose();
            ms.translate(jeiX, jeiY, 200);
            int xoffset = -3;
            AllGuiTextures.STOCK_KEEPER_REQUEST_BLUEPRINT_LEFT.render(pGuiGraphics, xoffset, -3);
            xoffset += 10;
            for (int i = 0; i <= (recipesToOrder.size() - 1) * 5; i++) {
                AllGuiTextures.STOCK_KEEPER_REQUEST_BLUEPRINT_MIDDLE.render(pGuiGraphics, xoffset, -3);
                xoffset += 4;
            }
            AllGuiTextures.STOCK_KEEPER_REQUEST_BLUEPRINT_RIGHT.render(pGuiGraphics, xoffset, -3);

            for (int index = 0; index < recipesToOrder.size(); index++) {
                CraftableGenericStack craftableBigItemStack = recipesToOrder.get(index);
                boolean isStackHovered = index == hoveredSlot.getSecond() && -2 == hoveredSlot.getFirst();
                ms.pushPose();
                ms.translate(index * colWidth, 0, 0);
                renderItemEntry(pGuiGraphics, 1, craftableBigItemStack, isStackHovered, true);
                ms.popPose();
            }

            ms.popPose();
        }

        ms.popPose();
    }

    private int getMaxScroll() {
        int visibleHeight = windowHeight - 84;
        int totalRows = 2;
        for (int i = 0; i < displayedItems.size(); i++) {
            List<BigGenericStack> list = displayedItems.get(i);
            if (list.isEmpty())
                continue;
            totalRows++;
            if (categories.size() > i && categories.get(i).hidden().isTrue())
                continue;
            totalRows += (int) Math.ceil(list.size() / (float) cols);
        }
        return Math.max(0, (totalRows * rowHeight - visibleHeight + 50) / rowHeight);
    }

    private void renderItemEntry(GuiGraphics graphics, float scale, BigGenericStack entry, boolean isStackHovered,
            boolean isRenderingOrders) {

        int customCount = entry.get().amount();

        if (!isRenderingOrders) {
            BigGenericStack order = orderForStack(entry.get());
            if (entry.get().amount() < BigItemStack.INF) {
                int forcedCount = forcedEntries.getCountOf(entry.get().key());
                if (forcedCount != 0)
                    customCount = Math.min(customCount, -forcedCount - 1);
                if (order != null)
                    customCount -= order.get().amount();
                customCount = Math.max(0, customCount);
            }
            AllGuiTextures.STOCK_KEEPER_REQUEST_SLOT.render(graphics, 0, 0);
        }

        boolean craftable = entry instanceof CraftableBigItemStack;
        PoseStack ms = graphics.pose();
        ms.pushPose();

        float scaleFromHover = 1;
        if (isStackHovered)
            scaleFromHover += .075f;

        ms.translate((colWidth - 18) / 2.0, (rowHeight - 18) / 2.0, 0);
        ms.translate(18 / 2.0, 18 / 2.0, 0);
        ms.scale(scale, scale, scale);
        ms.scale(scaleFromHover, scaleFromHover, scaleFromHover);
        ms.translate(-18 / 2.0, -18 / 2.0, 0);
        if (customCount != 0 || craftable)
            GenericContentExtender.registrationOf(entry.get().key())
                    .clientProvider().guiHandler()
                    .renderSlot(graphics, entry.get().key(), 0, 0);

        ms.popPose();

        ms.pushPose();
        ms.translate(0, 0, 200);
        if (customCount != 0 || craftable) {
            ms.pushPose();
            ms.translate(1, 1, 0);
            boolean renderedResourceAmount = CFLClientBridge.tryRenderStockKeeperAmount(
                    graphics, entry.asStack().stack, customCount);
            ms.popPose();
            if (!renderedResourceAmount) {
                GenericContentExtender.registrationOf(entry.get().key())
                        .clientProvider().guiHandler()
                        .renderDecorations(graphics, entry.get().key(), customCount, 1, 1);
            }
        }

        ms.popPose();
    }

    @Override
    protected void renderForeground(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTicks) {
        super.renderForeground(graphics, mouseX, mouseY, partialTicks);
        Couple<Integer> hoveredSlot = getHoveredSlot(mouseX, mouseY);

        // Render tooltip of hovered item
        if (hoveredSlot != noneHovered) {
            int slot = hoveredSlot.getSecond();
            boolean recipeHovered = hoveredSlot.getFirst() == -2;
            boolean orderHovered = hoveredSlot.getFirst() == -1;
            BigGenericStack entry = recipeHovered ? recipesToOrder.get(slot)
                    : orderHovered ? itemsToOrder.get(slot)
                            : displayedItems.get(hoveredSlot.getFirst())
                                    .get(slot);

            ArrayList<Component> lines = new ArrayList<>(CFLClientBridge.tooltipLines(
                    entry.asStack().stack, entry.get().amount(), recipeHovered, orderHovered));
            if (lines.isEmpty()) {
                lines.addAll(GenericContentExtender.registrationOf(entry.get().key())
                        .clientProvider().guiHandler()
                        .tooltipBuilder(entry.get().key(), entry.get().amount()));
                if (recipeHovered && !lines.isEmpty())
                    lines.set(0, CreateLang.translateDirect("gui.stock_keeper.craft", lines.getFirst()
                            .copy()));
            }
            graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
        }

        // Render tooltip of address input
        if (addressBox.getValue()
                .isBlank() && !addressBox.isFocused() && addressBox.isHovered()) {
            graphics.renderComponentTooltip(font, List.of(CreateLang.translate("gui.factory_panel.restocker_address")
                    .color(ScrollInput.HEADER_RGB)
                    .component(),
                    CreateLang.translate("gui.schedule.lmb_edit")
                            .style(ChatFormatting.DARK_GRAY)
                            .style(ChatFormatting.ITALIC)
                            .component()),
                    mouseX, mouseY);
        }
    }

    @Override
    public List<BigGenericStack> itemsToOrder() {
        return itemsToOrder;
    }

    @Override
    public List<CraftableGenericStack> recipesToOrder() {
        return recipesToOrder;
    }

    @Override
    public Level world() {
        return playerInventory.player.level();
    }

    @Nullable
    @Override
    public BigGenericStack orderForStack(GenericStack stack) {
        if (orderForStackCallCount.get() > 5000) {
            return null;
        }
        orderForStackCallCount.set(orderForStackCallCount.get() + 1);

        for (BigGenericStack entry : itemsToOrder)
            if (entry.get().canStack(stack))
                return entry;
        return null;
    }

    @Override
    public GenericInventorySummary stockSnapshot() {
        if (cachedSummary != null)
            return cachedSummary;

        orderForStackCallCount.set(0);

        cachedSummary = GenericInventorySummary.empty();
        if (ClientScreenStorage.stacks != null) {
            ClientScreenStorage.stacks.forEach(stack -> {
                if (stack.amount() > MAX_REPORTED_STACK_AMOUNT) {
                    if (CFLBridge.isPackageResource(stack)) {
                        cachedSummary.add(stack);
                    } else {
                        cachedSummary.add(stack.withAmount(MAX_REPORTED_STACK_AMOUNT));
                    }
                } else {
                    cachedSummary.add(stack);
                }
            });
        }
        return cachedSummary;
    }

    private boolean isConfirmHovered(int mouseX, int mouseY) {
        int confirmX = getGuiLeft() + 143;
        int confirmY = getGuiTop() + windowHeight - 39;
        int confirmW = 78;
        int confirmH = 18;

        if (mouseX < confirmX || mouseX >= confirmX + confirmW)
            return false;
        return mouseY >= confirmY && mouseY < confirmY + confirmH;
    }

    @Override
    public boolean mouseClicked(double pMouseX, double pMouseY, int pButton) {
        boolean lmb = pButton == GLFW.GLFW_MOUSE_BUTTON_LEFT;
        boolean rmb = pButton == GLFW.GLFW_MOUSE_BUTTON_RIGHT;

        // Search
        if (rmb && searchBox.isMouseOver(pMouseX, pMouseY)) {
            searchBox.setValue("");
            refreshSearchNextTick = true;
            moveToTopNextTick = true;
            searchBox.setFocused(true);
            syncRecipeViewers();
            return true;
        }

        if (addressBox.isFocused()) {
            if (addressBox.isHovered())
                return addressBox.mouseClicked(pMouseX, pMouseY, pButton);
            addressBox.setFocused(false);
        }
        if (searchBox.isFocused()) {
            if (searchBox.isHovered())
                return searchBox.mouseClicked(pMouseX, pMouseY, pButton);
            searchBox.setFocused(false);
        }

        // Scroll bar
        int barX = itemsX + cols * colWidth - 1;
        if (getMaxScroll() > 0 && lmb && pMouseX > barX && pMouseX <= barX + 8 && pMouseY > getGuiTop() + 15
                && pMouseY < getGuiTop() + windowHeight - 82) {
            scrollHandleActive = true;
            if (minecraft != null && minecraft.isWindowActive())
                GLFW.glfwSetInputMode(minecraft.getWindow()
                        .getWindow(), 208897, GLFW.GLFW_CURSOR_HIDDEN);
            return true;
        }

        Couple<Integer> hoveredSlot = getHoveredSlot((int) pMouseX, (int) pMouseY);

        // Confirm
        if (lmb && isConfirmHovered((int) pMouseX, (int) pMouseY)) {
            sendIt();
            playUiSound(SoundEvents.UI_BUTTON_CLICK.value(), 1, 1);
            return true;
        }

        // Category hiding
        int localY = (int) (pMouseY - itemsY);
        if (itemScroll.settled() && lmb && !categories.isEmpty() && pMouseX >= itemsX
                && pMouseX < itemsX + cols * colWidth && pMouseY >= getGuiTop() + 16
                && pMouseY <= getGuiTop() + windowHeight - 80) {
            for (int categoryIndex = 0; categoryIndex < displayedItems.size(); categoryIndex++) {
                GenericSearch.CategoryEntry entry = categories.get(categoryIndex);
                if (Mth.floor((localY - entry.y().intValue()) / (float) rowHeight + itemScroll.getChaseTarget()) != 0)
                    continue;
                if (displayedItems.get(categoryIndex)
                        .isEmpty())
                    continue;
                int indexOf = entry.targetCategory();
                if (indexOf >= menu.portableStockTicker.categories.size())
                    continue;

                if (entry.hidden().isFalse()) {
                    hiddenCategories.add(indexOf);
                    playUiSound(SoundEvents.ITEM_FRAME_ROTATE_ITEM, 1f, 1.5f);
                } else {
                    hiddenCategories.remove(indexOf);
                    playUiSound(SoundEvents.ITEM_FRAME_ROTATE_ITEM, 1f, 0.675f);
                }

                refreshSearchNextTick = true;
                moveToTopNextTick = false;
                return true;
            }
        }

        if (hoveredSlot == noneHovered || !lmb && !rmb)
            return super.mouseClicked(pMouseX, pMouseY, pButton);

        // Items
        boolean orderClicked = hoveredSlot.getFirst() == -1;
        boolean recipeClicked = hoveredSlot.getFirst() == -2;
        BigGenericStack entry = recipeClicked ? recipesToOrder.get(hoveredSlot.getSecond())
                : orderClicked ? itemsToOrder.get(hoveredSlot.getSecond())
                        : displayedItems.get(hoveredSlot.getFirst())
                                .get(hoveredSlot.getSecond());

        int transfer;
        boolean isPackageResource = CFLBridge.isPackageResource(entry) && !recipeClicked;
        if (isPackageResource) {
            transfer = hasControlDown() ? 1 : hasShiftDown() ? 100 : 1000;
        } else {
            transfer = hasShiftDown() ? GenericContentExtender.registrationOf(entry.get().key())
                    .provider().stackSize(entry.get().key())
                    : hasControlDown() ? 10 : 1;
        }

        if (recipeClicked && entry instanceof CraftableGenericStack cbis) {
            if (rmb && cbis.get().amount() == 0) {
                recipesToOrder.remove(cbis);
                return true;
            }
            requestCraftable(cbis, rmb ? -transfer : transfer);
            return true;
        }

        BigGenericStack existingOrder = orderForStack(entry.get());
        if (existingOrder == null) {
            if (itemsToOrder.size() >= cols || rmb)
                return true;
            itemsToOrder.add(existingOrder = BigGenericStack.of(entry.get().withAmount(0)));
            playUiSound(SoundEvents.WOOL_STEP, 0.75f, 1.2f);
            playUiSound(SoundEvents.BAMBOO_WOOD_STEP, 0.75f, 0.8f);
        }

        int current = existingOrder.get().amount();

        if (isPackageResource) {
            int newAmount = CFLBridge.adjustAmount(entry.asStack().stack, current, !(rmb || orderClicked),
                    hasShiftDown(), hasControlDown(), 0, Math.max(0, entry.get().amount()), 1,
                    orderClicked ? CFLBridge.StockInteraction.ORDER : CFLBridge.StockInteraction.INVENTORY);
            if (newAmount <= 0) {
                itemsToOrder.remove(existingOrder);
                playUiSound(SoundEvents.WOOL_STEP, 0.75f, 1.8f);
                playUiSound(SoundEvents.BAMBOO_WOOD_STEP, 0.75f, 1.8f);
            } else {
                existingOrder.setAmount(newAmount);
            }
            return true;
        }

        if (rmb || orderClicked) {
            existingOrder.setAmount(current - transfer);
            if (existingOrder.get().amount() <= 0) {
                itemsToOrder.remove(existingOrder);
                playUiSound(SoundEvents.WOOL_STEP, 0.75f, 1.8f);
                playUiSound(SoundEvents.BAMBOO_WOOD_STEP, 0.75f, 1.8f);
            }
            return true;
        }

        existingOrder.setAmount(current + Math.min(transfer, entry.get().amount() - current));
        return true;
    }

    public void requestCraftable(CraftableGenericStack cbis, int requestedDifference) {
        orderForStackCallCount.set(0);
        Optional<CFLBridge.CraftingData> craftingData = CFLBridge.getCraftingData(cbis.asStack());
        if (craftingData.isPresent()) {
            requestCustomFluidCraftable(cbis, requestedDifference, craftingData.orElseThrow());
            return;
        }
        RecipeRequestHelper.requestCraftable(this, cbis, requestedDifference);
        if (cbis.get().amount() <= 0)
            recipesToOrder.remove(cbis);
    }

    private void requestCustomFluidCraftable(CraftableGenericStack cbis, int requestedDifference,
            CFLBridge.CraftingData craftingData) {
        int outputCount = craftingData.outputCount();
        List<BigItemStack> requirements = craftingData.requirements();
        if (outputCount <= 0)
            return;

        int currentAmount = cbis.get().amount();
        boolean remove = requestedDifference < 0;
        if (remove)
            requestedDifference = Math.max(-currentAmount, requestedDifference);
        if (requestedDifference == 0)
            return;

        int requestedSets = Mth.ceil(Math.abs(requestedDifference) / (float) outputCount);
        int sets;
        if (remove) {
            sets = Math.min(requestedSets, currentAmount / outputCount);
        } else {
            if (!canFitCustomRequirements(requirements))
                return;
            sets = Math.min(requestedSets, getCustomCraftableSets(requirements));
        }
        if (sets <= 0)
            return;

        int amountDelta = sets * outputCount;
        cbis.setAmount(currentAmount + (remove ? -amountDelta : amountDelta));

        for (BigItemStack req : requirements) {
            GenericStack reqGeneric = GenericStack.wrap(req.stack);
            BigGenericStack orderEntry = orderForStack(reqGeneric.withAmount(0));
            int delta = req.count * sets;
            if (remove) {
                if (orderEntry == null)
                    continue;
                orderEntry.setAmount(orderEntry.get().amount() - delta);
                if (orderEntry.get().amount() <= 0) {
                    itemsToOrder.remove(orderEntry);
                    playUiSound(SoundEvents.WOOL_STEP, 0.75f, 1.8f);
                    playUiSound(SoundEvents.BAMBOO_WOOD_STEP, 0.75f, 1.8f);
                }
                continue;
            }

            if (orderEntry == null) {
                itemsToOrder.add(orderEntry = BigGenericStack.of(reqGeneric.withAmount(0)));
                playUiSound(SoundEvents.WOOL_STEP, 0.75f, 1.2f);
                playUiSound(SoundEvents.BAMBOO_WOOD_STEP, 0.75f, 0.8f);
            }
            orderEntry.setAmount(orderEntry.get().amount() + delta);
        }

        if (cbis.get().amount() <= 0)
            recipesToOrder.remove(cbis);
    }

    private boolean canFitCustomRequirements(List<BigItemStack> requirements) {
        int types = itemsToOrder.size();
        List<ItemStack> newTypes = new ArrayList<>();
        for (BigItemStack req : requirements) {
            if (hasCustomOrder(req.stack) || hasMatchingStack(newTypes, req.stack))
                continue;
            newTypes.add(req.stack);
            if (++types > cols)
                return false;
        }
        return true;
    }

    private int getCustomCraftableSets(List<BigItemStack> requirements) {
        GenericInventorySummary summary = stockSnapshot();
        int sets = Integer.MAX_VALUE;
        for (BigItemStack req : requirements) {
            int available = summary.getCountOf(GenericStack.wrap(req.stack).key()) - getCustomOrderCount(req.stack);
            sets = Math.min(sets, available / req.count);
        }
        return sets == Integer.MAX_VALUE ? 0 : Math.max(0, sets);
    }

    private int getCustomOrderCount(ItemStack target) {
        int total = 0;
        for (BigGenericStack order : itemsToOrder) {
            if (ItemStack.isSameItemSameComponents(order.asStack().stack, target))
                total += order.get().amount();
        }
        return total;
    }

    private boolean hasCustomOrder(ItemStack target) {
        for (BigGenericStack order : itemsToOrder) {
            if (ItemStack.isSameItemSameComponents(order.asStack().stack, target))
                return true;
        }
        return false;
    }

    private boolean hasMatchingStack(List<ItemStack> stacks, ItemStack target) {
        for (ItemStack stack : stacks) {
            if (ItemStack.isSameItemSameComponents(stack, target))
                return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double pMouseX, double pMouseY, int pButton) {
        if (pButton == GLFW.GLFW_MOUSE_BUTTON_LEFT && scrollHandleActive) {
            scrollHandleActive = false;
            if (minecraft != null && minecraft.isWindowActive())
                GLFW.glfwSetInputMode(minecraft.getWindow()
                        .getWindow(), 208897, GLFW.GLFW_CURSOR_NORMAL);
        }
        return super.mouseReleased(pMouseX, pMouseY, pButton);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (addressBox.mouseScrolled(mouseX, mouseY, scrollX, scrollY))
            return true;

        Couple<Integer> hoveredSlot = getHoveredSlot((int) mouseX, (int) mouseY);
        boolean noHover = hoveredSlot == noneHovered;

        if (noHover || hoveredSlot.getFirst() >= 0 && !hasShiftDown() && getMaxScroll() != 0) {
            int maxScroll = getMaxScroll();
            int direction = (int) (Math.ceil(Math.abs(scrollY)) * -Math.signum(scrollY));
            float newTarget = Mth.clamp(Math.round(itemScroll.getChaseTarget() + direction), 0, maxScroll);
            itemScroll.chase(newTarget, 0.5, LerpedFloat.Chaser.EXP);
            return true;
        }
        try {
            boolean orderClicked = hoveredSlot.getFirst() == -1;
            boolean recipeClicked = hoveredSlot.getFirst() == -2;
            BigGenericStack entry = recipeClicked ? recipesToOrder.get(hoveredSlot.getSecond())
                    : orderClicked ? itemsToOrder.get(hoveredSlot.getSecond())
                            : displayedItems.get(hoveredSlot.getFirst())
                                    .get(hoveredSlot.getSecond());

            boolean remove = scrollY < 0;
            boolean isPackageResourceScroll = CFLBridge.isPackageResource(entry) && !recipeClicked;
            int steps = Mth.ceil(Math.abs(scrollY));
            int transfer;
            if (isPackageResourceScroll) {
                transfer = hasControlDown() ? steps : hasShiftDown() ? steps * 100 : steps * 1000;
            } else {
                transfer = steps * (hasControlDown() ? 10 : 1);
            }

            if (recipeClicked && entry instanceof CraftableGenericStack cbis) {
                requestCraftable(cbis, remove ? -transfer : transfer);
                return true;
            }

            if (recipeClicked && entry instanceof CraftableGenericStack cbis) {
                requestCraftable(cbis, remove ? -transfer : transfer);
                return true;
            }

            BigGenericStack existingOrder = orderClicked ? entry : orderForStack(entry.get());
            if (existingOrder == null) {
                if (itemsToOrder.size() >= cols || remove)
                    return true;
                if (entry != null) {
                    itemsToOrder.add(existingOrder = BigGenericStack.of(entry.get().withAmount(0)));
                }
                playUiSound(SoundEvents.WOOL_STEP, 0.75f, 1.2f);
                playUiSound(SoundEvents.BAMBOO_WOOD_STEP, 0.75f, 0.8f);
            }

            int current = existingOrder != null ? existingOrder.get().amount() : 0;

            if (isPackageResourceScroll) {
                GenericInventorySummary summary = GenericInventorySummary.empty();
                for (List<BigGenericStack> stackList : displayedItems) {
                    for (BigGenericStack stack : stackList) {
                        summary.add(stack.get());
                    }
                }
                int newAmount = CFLBridge.adjustAmount(entry.asStack().stack, current, !remove, hasShiftDown(),
                        hasControlDown(), 0, Math.max(0, summary.getCountOf(entry.get().key())), steps,
                        orderClicked ? CFLBridge.StockInteraction.ORDER : CFLBridge.StockInteraction.INVENTORY);
                if (newAmount <= 0) {
                    itemsToOrder.remove(existingOrder);
                    playUiSound(SoundEvents.WOOL_STEP, 0.75f, 1.8f);
                    playUiSound(SoundEvents.BAMBOO_WOOD_STEP, 0.75f, 1.8f);
                } else {
                    existingOrder.setAmount(newAmount);
                    if (newAmount != current && current != 0)
                        playUiSound(AllSoundEvents.SCROLL_VALUE.getMainEvent(), 0.25f, 1.2f);
                }
                return true;
            }

            if (remove) {
                existingOrder.setAmount(current - transfer);
                if (existingOrder.get().amount() <= 0) {
                    itemsToOrder.remove(existingOrder);
                    playUiSound(SoundEvents.WOOL_STEP, 0.75f, 1.8f);
                    playUiSound(SoundEvents.BAMBOO_WOOD_STEP, 0.75f, 1.8f);
                } else if (existingOrder.get().amount() != current)
                    playUiSound(AllSoundEvents.SCROLL_VALUE.getMainEvent(), 0.25f, 1.2f);
                return true;
            }

            GenericInventorySummary summary = GenericInventorySummary.empty();
            for (List<BigGenericStack> stackList : displayedItems) {
                for (BigGenericStack stack : stackList) {
                    summary.add(stack.get());
                }
            }
            if (existingOrder != null) {
                existingOrder.setAmount(current + Math.min(transfer, summary.getCountOf(entry.get().key()) - current));
            }

            if (existingOrder != null && existingOrder.get().amount() != current && current != 0)
                playUiSound(AllSoundEvents.SCROLL_VALUE.getMainEvent(), 0.25f, 1.2f);

            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    public boolean mouseDragged(double pMouseX, double pMouseY, int pButton, double pDragX, double pDragY) {
        if (pButton != GLFW.GLFW_MOUSE_BUTTON_LEFT || !scrollHandleActive)
            return super.mouseDragged(pMouseX, pMouseY, pButton, pDragX, pDragY);

        if (minecraft == null) {
            return false;
        }
        Window window = minecraft.getWindow();
        double scaleX = window.getGuiScaledWidth() / (double) window.getScreenWidth();
        double scaleY = window.getGuiScaledHeight() / (double) window.getScreenHeight();

        int windowH = windowHeight - 92;
        int totalH = getMaxScroll() * rowHeight + windowH;
        int barSize = Math.max(5, Mth.floor((float) windowH / totalH * (windowH - 2)));

        int minY = getGuiTop() + 15 + barSize / 2;
        int maxY = getGuiTop() + 15 + windowH - barSize / 2;

        if (barSize >= windowH - 2)
            return true;

        int barX = itemsX + cols * colWidth;
        double target = (pMouseY - getGuiTop() - 15 - barSize / 2.0) * totalH / (windowH - 2) / rowHeight;
        itemScroll.chase(Mth.clamp(target, 0, getMaxScroll()), 0.8, LerpedFloat.Chaser.EXP);

        if (minecraft.isWindowActive()) {
            double forceX = (barX + 2) / scaleX;
            double forceY = Mth.clamp(pMouseY, minY, maxY) / scaleY;
            GLFW.glfwSetCursorPos(window.getWindow(), forceX, forceY);
        }

        return true;
    }

    @Override
    public boolean charTyped(char pCodePoint, int pModifiers) {
        if (addressBox.isFocused() && addressBox.charTyped(pCodePoint, pModifiers))
            return true;
        String s = searchBox.getValue();
        if (!searchBox.charTyped(pCodePoint, pModifiers))
            return false;
        if (!Objects.equals(s, searchBox.getValue())) {
            refreshSearchNextTick = true;
            moveToTopNextTick = true;
            syncRecipeViewers();
        }
        return true;
    }

    @Override
    public boolean keyPressed(int pKeyCode, int pScanCode, int pModifiers) {
        if (pKeyCode == GLFW.GLFW_KEY_ENTER && searchBox.isFocused()) {
            searchBox.setFocused(false);
            return true;
        }

        if (pKeyCode == GLFW.GLFW_KEY_ENTER && hasShiftDown()) {
            sendIt();
            return true;
        }

        if (addressBox.isFocused() && addressBox.keyPressed(pKeyCode, pScanCode, pModifiers))
            return true;

        String s = searchBox.getValue();
        if (!searchBox.keyPressed(pKeyCode, pScanCode, pModifiers))
            return searchBox.isFocused() && searchBox.isVisible() && pKeyCode != 256 || super.keyPressed(pKeyCode,
                    pScanCode,
                    pModifiers);
        if (!Objects.equals(s, searchBox.getValue())) {
            refreshSearchNextTick = true;
            moveToTopNextTick = true;
            syncRecipeViewers();
        }
        return true;
    }

    private void sendIt() {
        // revalidateOrders();
        if (itemsToOrder.isEmpty())
            return;

        forcedEntries = GenericInventorySummary.empty();
        GenericInventorySummary summary = GenericInventorySummary.empty();
        for (List<BigGenericStack> stackList : displayedItems) {
            for (BigGenericStack stack : stackList) {
                summary.add(stack.get());
            }
        }
        for (BigGenericStack toOrder : itemsToOrder) {
            // momentarily cut the displayed stack size until the stock updates come in
            int countOf = summary.getCountOf(toOrder.get().key());
            if (countOf == BigItemStack.INF)
                continue;
            forcedEntries.add(toOrder.get().withAmount(-1 - Math.max(0, countOf - toOrder.get().amount())));
        }

        List<BigItemStack> stacks = new ArrayList<>(itemsToOrder.size());
        for (BigGenericStack stack : itemsToOrder) {
            stacks.add(stack.asStack());
        }
        PackageOrderWithCrafts order = PackageOrderWithCrafts.simple(stacks);

        if (!itemsToOrder.isEmpty() && !recipesToOrder.isEmpty()) {
            List<PackageOrderWithCrafts.CraftingEntry> craftList = new ArrayList<>();
            for (CraftableGenericStack cbis : recipesToOrder) {
                if (!(cbis.asStack().recipe instanceof CraftingRecipe cr))
                    continue;
                PackageOrder pattern = new PackageOrder(
                        FactoryPanelScreen.convertRecipeToPackageOrderContext(cr, stacks, true));
                int count = cbis.get().amount() / cbis.outputCount(playerInventory.player.level());
                craftList.add(new PackageOrderWithCrafts.CraftingEntry(pattern, count));
            }
            order = new PackageOrderWithCrafts(order.orderedStacks(), craftList);
        }

        CatnipServices.NETWORK.sendToServer(
                new SendPackage(GenericOrder.of(order),
                        addressBox.getValue()));
        menu.portableStockTicker.previouslyUsedAddress = addressBox.getValue();

        itemsToOrder = new ArrayList<>();
        recipesToOrder = new ArrayList<>();
        // blockEntity.ticksSinceLastUpdate = 10;
        successTicks = 1;
        ClientScreenStorage.manualUpdate();

    }

    private Component getTroubleshootingMessage() {
        if (currentItemSource == null)
            return CreateLang.translate("gui.stock_keeper.checking_stocks")
                    .component();
        if (currentItemSource.isEmpty())
            return CreateLang.translate("gui.stock_keeper.inventories_empty")
                    .component();
        return CreateLang.translate("gui.stock_keeper.no_search_results")
                .component();
    }

    private void syncRecipeViewers() {
        if (searchBox == null)
            return;
        StockKeeperRequestScreen.SearchSyncMode syncEnabled = AllConfigs.client().syncRecipeViewerSearch.get();
        if (syncEnabled == StockKeeperRequestScreen.SearchSyncMode.NONE)
            return;

        String text = searchBox.getValue();

        // Sync with JEI if loaded
        if (Mods.JEI.isLoaded() && CMPJEI.runtime != null) {
            try {
                CMPJEI.runtime.getIngredientFilter().setFilterText(text);
            } catch (Throwable t) {
                // JEI sync failed
                CreateMobilePackages.LOGGER.debug("JEI search sync failed", t);
            }
        }

        // Sync with EMI if loaded
        if (Mods.EMI.isLoaded()) {
            try {
                de.theidler.create_mobile_packages.compat.emi.CMPEMI.setSearchText(text);
            } catch (Throwable t) {
                // EMI sync failed
                CreateMobilePackages.LOGGER.debug("EMI search sync failed", t);
            }
        }
    }

    @Override
    public void removed() {
        CatnipServices.NETWORK.sendToServer(new HiddenCategoriesPacket(new ArrayList<>(hiddenCategories)));
        CatnipServices.NETWORK.sendToServer(new SendPackage(GenericOrder.empty(), addressBox.getValue()));
        super.removed();
    }

    @Override
    public List<ItemStack> categories() {
        return menu.portableStockTicker.categories;
    }

    @Override
    public Set<Integer> hiddenCategories() {
        return hiddenCategories;
    }

    @Override
    public List<List<BigGenericStack>> currentItemSource() {
        return currentItemSource;
    }

    @Override
    public List<Rect2i> getExtraAreas() {
        return extraAreas;
    }

    public Optional<Pair<Object, Rect2i>> getHoveredIngredient(int mouseX, int mouseY) {
        Couple<Integer> hoveredSlot = getHoveredSlot(mouseX, mouseY);

        if (hoveredSlot != noneHovered) {
            int index = hoveredSlot.getSecond();
            boolean recipeHovered = hoveredSlot.getFirst() == -2;
            boolean orderHovered = hoveredSlot.getFirst() == -1;

            int x, y;
            BigGenericStack entry;
            if (recipeHovered) {
                int jeiX = getGuiLeft() + (windowWidth - colWidth * recipesToOrder.size()) / 2 + 1;
                int jeiY = orderY - 31;
                x = jeiX + (index * colWidth);
                y = jeiY;
                entry = recipesToOrder.get(index);
            } else if (orderHovered) {
                x = itemsX + index * colWidth;
                y = orderY;
                entry = itemsToOrder.get(index);
            } else {
                int categoryIndex = hoveredSlot.getFirst();
                int categoryY = categories.isEmpty() ? 0 : categories.get(categoryIndex).y().intValue();
                x = itemsX + (index % cols) * colWidth;
                y = itemsY + categoryY + (categories.isEmpty() ? 4 : rowHeight) + (index / cols) * rowHeight;
                entry = displayedItems.get(categoryIndex).get(index);
            }

            Rect2i bounds = new Rect2i(x, y, 18, 18);
            Object ingredient = entry.asStack().stack.copy();
            if (CFLBridge.isFluidResource(entry)) {
                FluidStack fluid = CFLBridge.fluidOf(entry);
                if (!fluid.isEmpty()) {
                    ingredient = fluid.copy();
                }
            }
            return Optional.of(Pair.of(ingredient, bounds));
        }

        return Optional.empty();
    }
}
