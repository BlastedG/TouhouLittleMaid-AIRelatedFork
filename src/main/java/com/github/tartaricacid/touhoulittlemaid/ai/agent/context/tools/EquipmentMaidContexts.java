package com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.AbstractMaidContext;
import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.GameContextRegister;
import com.github.tartaricacid.touhoulittlemaid.compat.curios.CuriosCompat;
import com.github.tartaricacid.touhoulittlemaid.compat.curios.CuriosInventoryHelper;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.WritableBookContent;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.Map;

import static com.github.tartaricacid.touhoulittlemaid.ai.manager.setting.papi.StringConstant.*;

public final class EquipmentMaidContexts {
    /**
     * Always-on category: held items and worn armor are injected into every user message.
     * These are bounded in size and are referenced constantly during roleplay, so paying for
     * them on every turn is cheaper than a tool round-trip.
     */
    public static final String CATEGORY = "equipment";
    /**
     * On-demand category: backpack contents are unbounded (book pages, Apotheosis affixes, lore),
     * so they stay behind a {@code query_game_context} tool call.
     */
    public static final String INVENTORY_CATEGORY = "inventory";

    private static final String SUMMARY = "Held items, equipped armor, worn baubles, Curio accessories, and a backpack item list.";
    private static final String INVENTORY_SUMMARY = "Backpack contents, worn baubles, and Curio accessories, with full item details.";

    /**
     * Book text is the only unbounded part of the always-on rendering, so it gets truncated there.
     * It is truncated rather than dropped because a book held in the main hand is not reachable
     * through the inventory category, and would otherwise be unreadable.
     */
    private static final int MAX_PROMPT_BOOK_LENGTH = 300;
    /**
     * Hard per-item ceiling on the always-on path, so no single item can dominate the context.
     */
    private static final int MAX_PROMPT_ITEM_LENGTH = 500;
    /**
     * The always-on backpack listing is capped by entry count, so the model is told how many
     * entries were left out instead of silently seeing a truncated list.
     */
    private static final int MAX_PROMPT_INVENTORY_ENTRIES = 24;
    /**
     * Backstop on the joined backpack listing, for pathological cases such as a backpack full of
     * long anvil-renamed items.
     */
    private static final int MAX_PROMPT_INVENTORY_LENGTH = 1000;
    /**
     * Hard ceiling on the full on-demand inventory dump, so a backpack full of multi-page books
     * cannot blow up tool history NBT.
     */
    private static final int MAX_FULL_INVENTORY_CHARS = 16_000;

    private EquipmentMaidContexts() {
    }

    public static void registerAll(GameContextRegister register) {
        register.registerCategory(CATEGORY, SUMMARY, true);
        register.registerContext(CATEGORY, new MainHandItemContext());
        register.registerContext(CATEGORY, new OffHandItemContext());
        register.registerContext(CATEGORY, new ArmorItemsContext());
        register.registerContext(CATEGORY, new BackpackSummaryContext());
        register.registerContext(CATEGORY, new BaublesSummaryContext());
        if (CuriosCompat.isLoadedOrEnable()) {
            register.registerContext(CATEGORY, new CuriosSummaryContext());
        }

        register.registerCategory(INVENTORY_CATEGORY, INVENTORY_SUMMARY, false);
        register.registerContext(INVENTORY_CATEGORY, new InventoryItemsContext());
    }

    /**
     * Appends compact equipment and backpack summary lines for another maid (such as a banter partner),
     * matching the same bounded format used for the speaking maid's own prompt context.
     */
    public static void appendBriefEquipmentLines(List<String> lines, EntityMaid target, String labelPrefix) {
        String mainHand = formatItemStackBrief(target.getItemBySlot(EquipmentSlot.MAINHAND));
        if (StringUtils.isNotBlank(mainHand)) {
            lines.add("- %s main-hand: %s".formatted(labelPrefix, mainHand));
        }
        String offHand = formatItemStackBrief(target.getItemBySlot(EquipmentSlot.OFFHAND));
        if (StringUtils.isNotBlank(offHand)) {
            lines.add("- %s off-hand: %s".formatted(labelPrefix, offHand));
        }
        List<String> armor = Lists.newArrayList();
        target.getArmorSlots().forEach(stack -> {
            if (!stack.isEmpty()) {
                armor.add(formatItemStackBrief(stack));
            }
        });
        if (!armor.isEmpty()) {
            lines.add("- %s armor: %s".formatted(labelPrefix, StringUtils.join(armor, LIST_SEPARATORS)));
        }
        String backpack = summarizeForPrompt(collectBackpack(target, DetailLevel.NAME_ONLY));
        String spaceNote = formatBackpackSpaceNote(target);
        if (StringUtils.isNotBlank(backpack)) {
            lines.add("- %s backpack: %s %s".formatted(labelPrefix, backpack, spaceNote));
        } else {
            lines.add("- %s backpack: %s %s".formatted(labelPrefix, EMPTY, spaceNote));
        }
    }

    public static int countFreeBackpackSlots(EntityMaid maid) {
        var backpack = maid.getAvailableBackpackInv();
        int free = 0;
        for (int i = 0; i < backpack.getSlots(); i++) {
            if (backpack.getStackInSlot(i).isEmpty()) {
                free++;
            }
        }
        return free;
    }

    public static int getTotalBackpackSlots(EntityMaid maid) {
        return maid.getAvailableBackpackInv().getSlots();
    }

    public static String formatSlotSpaceNote(int freeSlots, int totalSlots) {
        int total = Math.max(0, totalSlots);
        int free = Math.max(0, Math.min(freeSlots, total));
        if (free == 0 && total > 0) {
            return "(0/%d slots free, FULL)".formatted(total);
        }
        return "(%d/%d slots free)".formatted(free, total);
    }

    public static String formatBackpackSpaceNote(EntityMaid maid) {
        return formatSlotSpaceNote(countFreeBackpackSlots(maid), getTotalBackpackSlots(maid));
    }

    private static final class MainHandItemContext extends AbstractMaidContext {
        private MainHandItemContext() {
            super("mainhand_item", "Main-hand");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return formatItemStackBrief(maid.getItemBySlot(EquipmentSlot.MAINHAND));
        }
    }

    private static final class OffHandItemContext extends AbstractMaidContext {
        private OffHandItemContext() {
            super("offhand_item", "Off-hand");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return formatItemStackBrief(maid.getItemBySlot(EquipmentSlot.OFFHAND));
        }
    }

    /**
     * On-demand inventory tool: every carried and equipped container in one place, with full item
     * detail. Holders differ per mod (backpack, TLM baubles, Curio accessories), so each group is
     * labelled to keep the origin unambiguous.
     */
    private static final class InventoryItemsContext extends AbstractMaidContext {
        private InventoryItemsContext() {
            super("inventory_items", "Equipped and carried items");
        }

        @Override
        public String getValue(EntityMaid maid) {
            List<String> sections = Lists.newArrayList();
            appendSection(sections, "Main-hand", collectMainHand(maid, DetailLevel.FULL));
            appendSection(sections, "Off-hand", collectOffHand(maid, DetailLevel.FULL));
            appendSection(sections, "Armor", collectArmor(maid, DetailLevel.FULL));
            List<String> backpackItems = collectBackpack(maid, DetailLevel.FULL);
            String backpackSpace = formatBackpackSpaceNote(maid);
            if (!backpackItems.isEmpty()) {
                sections.add("Backpack %s: %s".formatted(backpackSpace, StringUtils.join(backpackItems, LIST_SEPARATORS)));
            } else {
                sections.add("Backpack %s: %s".formatted(backpackSpace, EMPTY));
            }
            appendSection(sections, "Baubles", collectBaubles(maid, DetailLevel.FULL));
            appendSection(sections, "Curios", collectCurios(maid, DetailLevel.FULL));
            if (sections.isEmpty()) {
                return EMPTY;
            }
            String joined = StringUtils.join(sections, "\n");
            if (joined.length() > MAX_FULL_INVENTORY_CHARS) {
                return joined.substring(0, MAX_FULL_INVENTORY_CHARS)
                        + "\n[Inventory output truncated at %d characters]".formatted(MAX_FULL_INVENTORY_CHARS);
            }
            return joined;
        }
    }

    private static final class ArmorItemsContext extends AbstractMaidContext {
        private ArmorItemsContext() {
            super("armor_items", "Armor");
        }

        @Override
        public String getValue(EntityMaid maid) {
            List<String> items = Lists.newArrayList();
            maid.getArmorSlots().forEach(stack -> {
                if (!stack.isEmpty()) {
                    items.add(formatItemStackBrief(stack));
                }
            });
            if (items.isEmpty()) {
                return StringUtils.EMPTY;
            }
            return StringUtils.join(items, LIST_SEPARATORS);
        }
    }

    /**
     * Always-on backpack listing: names and counts only, so the model knows what the maid is
     * carrying without paying for item metadata on every turn. The {@code inventory} tool
     * category serves the full detail for the same slots.
     */
    private static final class BackpackSummaryContext extends AbstractMaidContext {
        private BackpackSummaryContext() {
            super("backpack_items", "Backpack");
        }

        @Override
        public String getValue(EntityMaid maid) {
            String items = summarizeForPrompt(collectBackpack(maid, DetailLevel.NAME_ONLY));
            String spaceNote = formatBackpackSpaceNote(maid);
            if (StringUtils.isBlank(items)) {
                return EMPTY + " " + spaceNote;
            }
            return items + " " + spaceNote;
        }
    }

    /**
     * Always-on bauble listing. Baubles are TLM's own equipment slot type, so this is always
     * available and is part of how the maid perceives her own loadout.
     */
    private static final class BaublesSummaryContext extends AbstractMaidContext {
        private BaublesSummaryContext() {
            super("bauble_items", "Baubles");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return summarizeForPrompt(collectBaubles(maid, DetailLevel.NAME_ONLY));
        }
    }

    /**
     * Always-on Curio listing. Empty when Curios is absent or disabled in config.
     */
    private static final class CuriosSummaryContext extends AbstractMaidContext {
        private CuriosSummaryContext() {
            super("curio_items", "Curios");
        }

        @Override
        public String getValue(EntityMaid maid) {
            return summarizeForPrompt(collectCurios(maid, DetailLevel.NAME_ONLY));
        }
    }

    private static List<String> collectMainHand(EntityMaid maid, DetailLevel level) {
        List<String> items = Lists.newArrayList();
        appendItem(items, maid.getItemBySlot(EquipmentSlot.MAINHAND), level);
        return items;
    }

    private static List<String> collectOffHand(EntityMaid maid, DetailLevel level) {
        List<String> items = Lists.newArrayList();
        appendItem(items, maid.getItemBySlot(EquipmentSlot.OFFHAND), level);
        return items;
    }

    private static List<String> collectArmor(EntityMaid maid, DetailLevel level) {
        List<String> items = Lists.newArrayList();
        maid.getArmorSlots().forEach(stack -> appendItem(items, stack, level));
        return items;
    }

    private static List<String> collectBackpack(EntityMaid maid, DetailLevel level) {
        var backpack = maid.getAvailableBackpackInv();
        if (level == DetailLevel.NAME_ONLY) {
            Map<String, Integer> counts = Maps.newLinkedHashMap();
            for (int i = 0; i < backpack.getSlots(); i++) {
                accumulateNameOnly(counts, backpack.getStackInSlot(i));
            }
            return formatAggregatedNameOnly(counts);
        }
        List<String> items = Lists.newArrayList();
        for (int i = 0; i < backpack.getSlots(); i++) {
            appendItem(items, backpack.getStackInSlot(i), level);
        }
        return items;
    }

    private static List<String> collectBaubles(EntityMaid maid, DetailLevel level) {
        var baubles = maid.getMaidBauble();
        if (level == DetailLevel.NAME_ONLY) {
            Map<String, Integer> counts = Maps.newLinkedHashMap();
            for (int i = 0; i < baubles.getSlots(); i++) {
                accumulateNameOnly(counts, baubles.getStackInSlot(i));
            }
            return formatAggregatedNameOnly(counts);
        }
        List<String> items = Lists.newArrayList();
        for (int i = 0; i < baubles.getSlots(); i++) {
            appendItem(items, baubles.getStackInSlot(i), level);
        }
        return items;
    }

    private static List<String> collectCurios(EntityMaid maid, DetailLevel level) {
        // Curios 是可选依赖。这个判断必须放在调用 helper 之前：
        // helper 直接引用 Curios 的类，未安装时会类加载失败。
        if (!CuriosCompat.isLoadedOrEnable()) {
            return Lists.newArrayList();
        }
        if (level == DetailLevel.NAME_ONLY) {
            Map<String, Integer> counts = Maps.newLinkedHashMap();
            for (ItemStack stack : CuriosInventoryHelper.getEquipped(maid)) {
                accumulateNameOnly(counts, stack);
            }
            return formatAggregatedNameOnly(counts);
        }
        List<String> items = Lists.newArrayList();
        for (ItemStack stack : CuriosInventoryHelper.getEquipped(maid)) {
            appendItem(items, stack, level);
        }
        return items;
    }

    private static void accumulateNameOnly(Map<String, Integer> counts, ItemStack stack) {
        if (!stack.isEmpty()) {
            String itemName = stack.getDisplayName().getString();
            counts.merge(itemName, stack.getCount(), Integer::sum);
        }
    }

    private static String formatCompactItemName(String itemName, int count) {
        return count == 1 ? itemName : ITEM_AND_COUNT_FORMAT.formatted(itemName, count);
    }

    private static List<String> formatAggregatedNameOnly(Map<String, Integer> counts) {
        List<String> items = Lists.newArrayListWithCapacity(counts.size());
        counts.forEach((name, count) -> items.add(formatCompactItemName(name, count)));
        return items;
    }

    private static void appendItem(List<String> items, ItemStack stack, DetailLevel level) {
        if (!stack.isEmpty()) {
            items.add(switch (level) {
                case FULL -> formatItemStack(stack);
                case PROMPT -> formatItemStackBrief(stack);
                case NAME_ONLY -> formatItemStackNameOnly(stack);
            });
        }
    }

    private static void appendSection(List<String> sections, String label, List<String> items) {
        if (!items.isEmpty()) {
            sections.add("%s: %s".formatted(label, StringUtils.join(items, LIST_SEPARATORS)));
        }
    }

    /**
     * 始终在线的列表统一走这里：按条数截断并明确告知遗漏数量，再加一层长度兜底，
     * 避免超长自定义名把上下文撑大。
     */
    private static String summarizeForPrompt(List<String> items) {
        if (items.isEmpty()) {
            return StringUtils.EMPTY;
        }
        int shown = Math.min(items.size(), MAX_PROMPT_INVENTORY_ENTRIES);
        String joined = StringUtils.join(items.subList(0, shown), LIST_SEPARATORS);
        if (items.size() > shown) {
            joined += " (+%d more)".formatted(items.size() - shown);
        }
        return StringUtils.abbreviate(joined, MAX_PROMPT_INVENTORY_LENGTH);
    }

    /**
     * How much detail to render. {@link #FULL} is used by the on-demand inventory tool, where the
     * cost is only paid when the model asks for it. {@link #PROMPT} is used by the always-on
     * equipment context and drops the parts that can grow without bound. {@link #NAME_ONLY} is
     * used by the always-on backpack listing, which keeps only names and counts.
     */
    private enum DetailLevel {
        FULL,
        PROMPT,
        NAME_ONLY
    }

    /**
     * Serializes an ItemStack into a descriptive string suitable for the AI agent context,
     * including every available detail. Used by the on-demand inventory tool.
     */
    private static String formatItemStack(ItemStack stack) {
        return renderItemStack(stack, DetailLevel.FULL);
    }

    /**
     * Bounded variant used by the always-on equipment prompt context: book text is truncated and
     * deep item metadata (Apotheosis affixes, lore) is omitted, so a single item cannot bloat
     * every user message.
     */
    private static String formatItemStackBrief(ItemStack stack) {
        return renderItemStack(stack, DetailLevel.PROMPT);
    }

    /**
     * Names and counts only, with no item metadata. Used by the always-on backpack listing.
     */
    private static String formatItemStackNameOnly(ItemStack stack) {
        return renderItemStack(stack, DetailLevel.NAME_ONLY);
    }

    private static String renderItemStack(ItemStack stack, DetailLevel level) {
        if (stack.isEmpty()) {
            return level == DetailLevel.FULL ? EMPTY : StringUtils.EMPTY;
        }

        String itemName = stack.getDisplayName().getString();
        int count = stack.getCount();
        String base = level == DetailLevel.FULL
                ? ITEM_AND_COUNT_FORMAT.formatted(itemName, count)
                : formatCompactItemName(itemName, count);

        // Names and counts only: the always-on backpack listing must stay small.
        if (level == DetailLevel.NAME_ONLY) {
            return base;
        }

        boolean prompt = level == DetailLevel.PROMPT;
        StringBuilder sb = new StringBuilder(base);

        List<String> details = Lists.newArrayList();

        // 1. Enchantments (Regular gear and Stored Enchantments / Books)
        ItemEnchantments enchantments = EnchantmentHelper.getEnchantmentsForCrafting(stack);
        if (!enchantments.isEmpty()) {
            List<String> enchantNames = Lists.newArrayList();
            for (var entry : enchantments.entrySet()) {
                enchantNames.add(Enchantment.getFullname(entry.getKey(), entry.getIntValue()).getString());
            }
            details.add("Enchantments: [" + String.join(", ", enchantNames) + "]");
        }

        // 2. Written Book Content (Signed Book) - returns List<Component>
        WrittenBookContent writtenBook = stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
        if (writtenBook != null) {
            StringBuilder bookText = new StringBuilder();
            String author = writtenBook.author();
            if (StringUtils.isNotBlank(author)) {
                bookText.append("Author: ").append(author).append(", ");
            }
            List<Component> pages = writtenBook.getPages(false);
            if (!pages.isEmpty()) {
                bookText.append("Pages: ");
                for (int i = 0; i < pages.size(); i++) {
                    if (i > 0) bookText.append(" | ");
                    bookText.append("P").append(i + 1).append(": \"")
                            .append(pages.get(i).getString().replace("\n", " "))
                            .append("\"");
                }
            }
            details.add("Book Content: {" + capBookText(bookText.toString(), prompt) + "}");
        }

        // 3. Writable Book Content (Book and Quill) - returns Stream<String>
        WritableBookContent writableBook = stack.get(DataComponents.WRITABLE_BOOK_CONTENT);
        if (writableBook != null) {
            StringBuilder bookText = new StringBuilder();
            List<String> pages = writableBook.getPages(false).toList();
            if (!pages.isEmpty()) {
                bookText.append("Draft Pages: ");
                for (int i = 0; i < pages.size(); i++) {
                    if (i > 0) bookText.append(" | ");
                    bookText.append("P").append(i + 1).append(": \"")
                            .append(pages.get(i).replace("\n", " "))
                            .append("\"");
                }
            }
            details.add("Book Content: {" + capBookText(bookText.toString(), prompt) + "}");
        }

        // 4. Durability Status
        if (stack.isDamageableItem()) {
            int maxDamage = stack.getMaxDamage();
            int currentDurability = maxDamage - stack.getDamageValue();
            details.add("Durability: " + currentDurability + "/" + maxDamage);
        }

        // 5. Apotheosis Affixes, Sockets & Socketed Gems
        // Skipped on the always-on path: affixed gear routinely carries very long lore and affix lists.
        if (!prompt) {
            appendApotheosisData(stack, details);
        }

        // 6. Item Lore
        // Skipped on the always-on path for the same reason.
        ItemLore lore = stack.get(DataComponents.LORE);
        if (!prompt && lore != null && !lore.lines().isEmpty()) {
            List<String> loreLines = Lists.newArrayList();
            for (Component line : lore.lines()) {
                loreLines.add(line.getString());
            }
            details.add("Lore: [" + String.join(" | ", loreLines) + "]");
        }

        if (!details.isEmpty()) {
            sb.append(" (").append(String.join("; ", details)).append(")");
        }

        String rendered = sb.toString();
        return prompt ? StringUtils.abbreviate(rendered, MAX_PROMPT_ITEM_LENGTH) : rendered;
    }

    /**
     * Truncates book text on the always-on path. The full text stays available through the
     * inventory tool when the book is in the backpack.
     */
    private static String capBookText(String bookText, boolean prompt) {
        if (!prompt) {
            return bookText;
        }
        return StringUtils.abbreviate(bookText, MAX_PROMPT_BOOK_LENGTH);
    }

    /**
     * Safely inspects Apotheosis data without requiring the mod as a build dependency.
     */
    private static void appendApotheosisData(ItemStack stack, List<String> details) {
        CustomData customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData == null || (!customData.contains("affix_data") && !customData.contains("gem"))) {
            return;
        }

        CompoundTag tag = customData.copyTag();

        // Check if the item is Affixed Gear
        if (tag.contains("affix_data", Tag.TAG_COMPOUND)) {
            CompoundTag affixData = tag.getCompound("affix_data");
            List<String> apothDetails = Lists.newArrayList();

            // Rarity
            if (affixData.contains("rarity", Tag.TAG_STRING)) {
                String rarity = cleanId(affixData.getString("rarity"));
                apothDetails.add("Rarity: " + StringUtils.capitalize(rarity));
            }

            // Sockets Count
            if (affixData.contains("sockets", Tag.TAG_INT)) {
                apothDetails.add("Sockets: " + affixData.getInt("sockets"));
            }

            // Affixes List
            if (affixData.contains("affixes", Tag.TAG_COMPOUND)) {
                CompoundTag affixesTag = affixData.getCompound("affixes");
                List<String> affixList = Lists.newArrayList();
                for (String key : affixesTag.getAllKeys()) {
                    affixList.add(cleanId(key));
                }
                if (!affixList.isEmpty()) {
                    apothDetails.add("Affixes: [" + String.join(", ", affixList) + "]");
                }
            }

            // Socketed Gems Inspection
            List<String> socketedGems = Lists.newArrayList();
            if (affixData.contains("gems", Tag.TAG_LIST)) {
                ListTag gemsTag = affixData.getList("gems", Tag.TAG_COMPOUND);
                for (int i = 0; i < gemsTag.size(); i++) {
                    CompoundTag gemEntry = gemsTag.getCompound(i);
                    String gemId = "";
                    String gemRarity = "";

                    // Resolve Gem ID
                    if (gemEntry.contains("gem", Tag.TAG_STRING)) {
                        gemId = gemEntry.getString("gem");
                    } else if (gemEntry.contains("id", Tag.TAG_STRING)) {
                        gemId = gemEntry.getString("id");
                    } else if (gemEntry.contains("tag", Tag.TAG_COMPOUND)) {
                        CompoundTag subTag = gemEntry.getCompound("tag");
                        if (subTag.contains("gem", Tag.TAG_STRING)) {
                            gemId = subTag.getString("gem");
                        }
                    }

                    // Resolve Gem Rarity
                    if (gemEntry.contains("rarity", Tag.TAG_STRING)) {
                        gemRarity = gemEntry.getString("rarity");
                    } else if (gemEntry.contains("affix_data", Tag.TAG_COMPOUND)) {
                        CompoundTag subAffix = gemEntry.getCompound("affix_data");
                        if (subAffix.contains("rarity", Tag.TAG_STRING)) {
                            gemRarity = subAffix.getString("rarity");
                        }
                    }

                    if (StringUtils.isNotBlank(gemId)) {
                        String formattedGem = StringUtils.capitalize(cleanId(gemId));
                        if (StringUtils.isNotBlank(gemRarity)) {
                            formattedGem += " (" + StringUtils.capitalize(cleanId(gemRarity)) + ")";
                        }
                        socketedGems.add(formattedGem);
                    }
                }
            }

            // Report socketed gems or "none" if affixed item has no socketed gems
            if (socketedGems.isEmpty()) {
                apothDetails.add("Gems: none");
            } else {
                apothDetails.add("Gems: [" + String.join(", ", socketedGems) + "]");
            }

            if (!apothDetails.isEmpty()) {
                details.add("Apotheosis: {" + String.join(", ", apothDetails) + "}");
            }
        }

        // Standalone un-socketed Gem item (e.g. Gem sitting in inventory)
        if (tag.contains("gem", Tag.TAG_STRING) && !tag.contains("affix_data", Tag.TAG_COMPOUND)) {
            String gemId = cleanId(tag.getString("gem"));
            details.add("Gem: " + StringUtils.capitalize(gemId));
        }
    }

    /**
     * Cleans resource keys (e.g., "apotheosis:core/combatant" -> "combatant").
     */
    private static String cleanId(String rawId) {
        if (rawId.contains("/")) {
            rawId = rawId.substring(rawId.lastIndexOf('/') + 1);
        }
        if (rawId.contains(":")) {
            rawId = rawId.substring(rawId.indexOf(':') + 1);
        }
        return rawId;
    }
}