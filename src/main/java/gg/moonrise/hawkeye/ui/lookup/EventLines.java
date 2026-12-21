package gg.moonrise.hawkeye.ui.lookup;

import gg.moonrise.engine.message.Message;
import gg.moonrise.hawkeye.config.message.ActionMessages;
import gg.moonrise.hawkeye.config.message.LookupMessages;
import gg.moonrise.hawkeye.core.service.lookup.EventDestination;
import gg.moonrise.hawkeye.entity.action.ActionFamily;
import gg.moonrise.hawkeye.entity.event.StoredEvent;
import gg.moonrise.hawkeye.entity.payload.Payload;
import gg.moonrise.hawkeye.entity.payload.SignSides;
import gg.moonrise.hawkeye.util.serialize.EntityDetails;
import gg.moonrise.hawkeye.util.serialize.ItemDetails;
import gg.moonrise.hawkeye.util.serialize.ItemSummary;
import gg.moonrise.hawkeye.util.text.Durations;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Renders one result line per event from {@code messages.yml}: a pure function of the messages, the
 * name of this server (events of other servers get a location that is not clickable by default), the current
 * time, the server's time zone, how a click opens a book and whether the viewer gets the give button.
 *
 * @param teleport configured location command and viewer permission
 * @param lookup  the {@code lookup} messages
 * @param actions the {@code actions} messages
 * @param server  this server's name ({@code server.name})
 * @param now     the time ages are measured from
 * @param zone    the zone of {@code <date>}
 * @param books   the click event that opens a book for whoever clicks ({@link #CALLBACK_BOOKS} on a server)
 * @param give    whether a line that moved an item ends its target with the give button (the viewer is a player
 *                with {@code hawkeye.give})
 */
public record EventLines(@NotNull LookupMessages lookup, @NotNull ActionMessages actions, @NotNull String server,
        @NotNull Instant now, @NotNull ZoneId zone, @NotNull BookOpener books, boolean give,
        @NotNull TeleportLinks teleport) {

    /**
     * How long a book in a lookup line stays readable: a page is read within minutes, and a callback that
     * lived forever would keep every book a lookup ever showed in memory. Clicked after that, the server
     * answers that the callback has expired.
     */
    public static final Duration BOOK_LIFETIME = Duration.ofHours(1);

    /** Opens the book through an Adventure click callback, as often as it is clicked within {@link #BOOK_LIFETIME}. */
    public static final BookOpener CALLBACK_BOOKS = book -> ClickEvent.callback(audience -> audience.openBook(book),
            ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(BOOK_LIFETIME).build());

    private static final String MINECRAFT = "minecraft:";

    /** The click event that opens a book in a lookup line. */
    @FunctionalInterface
    public interface BookOpener {

        /**
         * A click event that opens a book for whoever clicks it. The type stays raw: main compiles against
         * Paper 1.21.1, whose Adventure has no type parameter on {@code ClickEvent}.
         *
         * @param book the book
         * @return the click event
         */
        @NotNull ClickEvent open(@NotNull Book book);
    }

    /**
     * One result line ({@code lookup.line}).
     *
     * @param event the event
     * @return the line
     */
    public @NotNull Component line(@NotNull StoredEvent event) {
        Instant at = Instant.ofEpochMilli(event.epochMillis());
        EventDestination destination = teleport.destinations().apply(event);
        return Message.of(lookup.getLine()).asComponent(
                literal("time", Durations.format(Duration.between(at, now))),
                literal("date", date(at)),
                literal("actor", event.actor().name()),
                Placeholder.component("action", action(event)),
                Placeholder.component("location", location(event, destination)),
                literal("server", destination.label()),
                literal("world", event.world()),
                literal("x", Integer.toString(event.x())),
                literal("y", Integer.toString(event.y())),
                literal("z", Integer.toString(event.z())),
                Placeholder.parsed("rolled-back", event.rolledBack() ? lookup.getRolledBackMarker() : ""));
    }

    /**
     * What happened ({@code <action>}): the action's template with its target (and the give button after an
     * item), amount, text and snapshot contents.
     *
     * @param event the event
     * @return the action text
     */
    public @NotNull Component action(@NotNull StoredEvent event) {
        Optional<Payload> payload = payload(event);
        Component target = payload.flatMap(Payload::itemNbt).flatMap(ItemDetails::of)
                .filter(details -> !details.isEmpty() && !event.subject().isEmpty())
                .map(details -> item(event.subject(), details))
                .orElseGet(() -> event.action().family() == ActionFamily.ENTITY && !event.subject().isEmpty()
                        ? entity(event.subject(), payload.orElse(null))
                        : target(event.subject()));
        return Message.of(template(event)).asComponent(
                Placeholder.component("target", withGive(target, event)),
                literal("amount", Integer.toString(event.amount())),
                Placeholder.component("text", payload.flatMap(EventLines::payloadText).orElse(Component.empty())),
                Placeholder.component("contents", payload.orElse(null) instanceof Payload.Snapshot snapshot
                        ? contents(snapshot, event.amount()) : Component.empty()));
    }

    /**
     * {@code <target>} followed by the give button ({@code lookup.item-give}, which runs {@code /hawkeye give}
     * with the event's id and server) when the viewer may give themselves items and the event moved one.
     */
    private @NotNull Component withGive(@NotNull Component target, @NotNull StoredEvent event) {
        if (!give || !event.hasItem() || lookup.getItemGive().isBlank()) {
            return target;
        }
        return Component.textOfChildren(target, Component.space(), Message.of(lookup.getItemGive()).asComponent(
                literal("id", Long.toString(event.id())), literal("server", event.server())));
    }

    /**
     * {@code <contents>} of an inventory snapshot: {@code lookup.snapshot-contents}, with a hover listing
     * one {@code lookup.snapshot-item} per slot in slot order ({@code lookup.snapshot-empty} without
     * items). A slot whose bytes are not readable item NBT is counted but not listed.
     *
     * @param snapshot the snapshot
     * @param amount   the number of items in it (the event's amount)
     * @return the contents text
     */
    public @NotNull Component contents(@NotNull Payload.Snapshot snapshot, int amount) {
        Component contents = Message.of(lookup.getSnapshotContents()).asComponent(
                literal("stacks", Integer.toString(snapshot.slots().size())),
                literal("amount", Integer.toString(amount)));
        List<Component> items = new ArrayList<>(snapshot.slots().size());
        snapshot.slots().stream().sorted(Comparator.comparingInt(Payload.Slot::index)).forEach(slot ->
                ItemSummary.of(slot.item()).ifPresent(item -> items.add(Message.of(lookup.getSnapshotItem())
                        .asComponent(
                                literal("amount", Integer.toString(item.count())),
                                literal("target", shortName(item.id())),
                                literal("slot", Integer.toString(slot.index()))))));
        if (snapshot.slots().isEmpty()) {
            return contents.hoverEvent(HoverEvent.showText(Message.of(lookup.getSnapshotEmpty()).asComponent()));
        }
        return items.isEmpty() ? contents
                : contents.hoverEvent(HoverEvent.showText(Component.join(JoinConfiguration.newlines(), items)));
    }

    /**
     * Where it happened ({@code <location>}): {@code lookup.location} (clickable) for this server,
     * {@code lookup.remote-location} for another.
     *
     * @param event the event
     * @return the location text
     */
    public @NotNull Component location(@NotNull StoredEvent event) {
        return location(event, teleport.destinations().apply(event));
    }

    private @NotNull Component location(@NotNull StoredEvent event, @NotNull EventDestination destination) {
        String template = destination.assigned() && destination.label().equals(server)
                ? lookup.getLocation() : lookup.getRemoteLocation();
        Component rendered = Message.of(template).asComponent(
                literal("world", event.world()),
                literal("x", Integer.toString(event.x())),
                literal("y", Integer.toString(event.y())),
                literal("z", Integer.toString(event.z())),
                literal("server", destination.label()));
        return teleport.location(rendered, event, destination);
    }

    /**
     * A namespaced value as shown in a line: without the {@code minecraft:} namespace and without
     * block-state properties ({@code minecraft:oak_stairs[facing=east]} reads {@code oak_stairs}).
     *
     * @param value a block state, material or entity type
     * @return the short name
     */
    public static @NotNull String shortName(@NotNull String value) {
        int properties = value.indexOf('[');
        String name = properties < 0 ? value : value.substring(0, properties);
        return name.startsWith(MINECRAFT) ? name.substring(MINECRAFT.length()) : name;
    }

    /**
     * {@code <target>}: the short name, with the full value as its hover.
     *
     * @param value a block state, material or entity type, or empty
     * @return the target, or an empty component for an empty value
     */
    public static @NotNull Component target(@NotNull String value) {
        if (value.isEmpty()) {
            return Component.empty();
        }
        return Component.text(shortName(value)).hoverEvent(HoverEvent.showText(Component.text(value)));
    }

    /**
     * {@code <target>} of an entity: {@code lookup.named-entity} for a player or an entity with a custom name,
     * otherwise the short type. The hover holds the full type, then {@code lookup.entity-uuid} and
     * {@code lookup.entity-max-health} when the event kept them; shift-clicking a target with a UUID inserts it
     * into the chat box.
     *
     * @param type    the namespaced entity type
     * @param payload the event's payload: an {@link Payload.EntityInfo}, an {@link Payload.Entity} snapshot (its
     *                custom name and base maximum health are read), an {@link Payload.EntityRef} (its UUID),
     *                anything else or {@code null} for none
     * @return the target
     */
    public @NotNull Component entity(@NotNull String type, @Nullable Payload payload) {
        EntityShown shown = switch (payload) {
            case Payload.EntityInfo info -> new EntityShown(info.name(), info.uuid(), info.maxHealth());
            case Payload.EntityRef ref -> new EntityShown(null, ref.uuid(), 0);
            case Payload.Entity snapshot -> EntityDetails.of(snapshot.bytes())
                    .map(details -> new EntityShown(details.customName(), null, details.maxHealth()))
                    .orElse(EntityShown.NONE);
            case null, default -> EntityShown.NONE;
        };
        List<Component> hover = new ArrayList<>();
        hover.add(Component.text(type));
        if (shown.uuid() != null) {
            hover.add(Message.of(lookup.getEntityUuid()).asComponent(literal("uuid", shown.uuid().toString())));
        }
        if (shown.maxHealth() > 0) {
            hover.add(Message.of(lookup.getEntityMaxHealth()).asComponent(
                    literal("health", health(shown.maxHealth()))));
        }
        String name = shown.name();
        Component target = (name == null || name.isBlank() ? Component.text(shortName(type))
                : Message.of(lookup.getNamedEntity()).asComponent(literal("name", name),
                        literal("type", shortName(type))))
                .hoverEvent(HoverEvent.showText(Component.join(JoinConfiguration.newlines(), hover)));
        return shown.uuid() == null ? target : target.insertion(shown.uuid().toString());
    }

    /**
     * A health value as shown: at most two decimals, none when whole ({@code 20}, {@code 26.5}).
     *
     * @param health the value
     * @return the text
     */
    public static @NotNull String health(double health) {
        return BigDecimal.valueOf(health).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /**
     * {@code <target>} of an item with a name, enchantments or a book: the short name, with a hover of the
     * full id followed by {@code lookup.item-name}, one {@code lookup.item-enchantment} per enchantment
     * and {@code lookup.item-book} or {@code lookup.item-writable-book}. A book with pages also gets
     * {@code lookup.item-read-hint} and opens when clicked.
     *
     * @param value   the item's material
     * @param details what the item shows
     * @return the target
     */
    public @NotNull Component item(@NotNull String value, @NotNull ItemDetails details) {
        List<Component> hover = new ArrayList<>();
        hover.add(Component.text(value));
        details.name().ifPresent(name -> hover.add(Message.of(lookup.getItemName()).asComponent(
                Placeholder.component("name", name))));
        for (ItemDetails.Enchantment enchantment : details.enchantments()) {
            hover.add(Message.of(lookup.getItemEnchantment()).asComponent(
                    literal("enchantment", shortName(enchantment.id())),
                    literal("level", Integer.toString(enchantment.level()))));
        }
        Optional<ItemDetails.BookContent> book = details.book();
        book.ifPresent(content -> hover.add(content.signed()
                ? Message.of(lookup.getItemBook()).asComponent(
                        literal("title", content.title()),
                        literal("author", content.author()),
                        literal("pages", Integer.toString(content.pages().size())))
                : Message.of(lookup.getItemWritableBook()).asComponent(
                        literal("pages", Integer.toString(content.pages().size())))));
        Optional<ItemDetails.BookContent> readable = book.filter(content -> !content.pages().isEmpty());
        readable.ifPresent(content -> hover.add(Message.of(lookup.getItemReadHint()).asComponent()));
        Component target = Component.text(shortName(value))
                .hoverEvent(HoverEvent.showText(Component.join(JoinConfiguration.newlines(), hover)));
        return readable.map(content -> target.clickEvent(books.open(Book.book(Component.text(content.title()),
                Component.text(content.author()), content.pages())))).orElse(target);
    }

    /**
     * {@code <text>}: the chat message or command line, the sign lines after an edit (only the side
     * that changed, when only one did), an inventory snapshot's detail (where a teleport went, the
     * death message), or the inventory of a virtual container transaction.
     *
     * @param event the event
     * @return the text, or empty when the event carries none
     */
    public static @NotNull Optional<Component> text(@NotNull StoredEvent event) {
        return payload(event).flatMap(EventLines::payloadText);
    }

    private static @NotNull Optional<Component> payloadText(@NotNull Payload payload) {
        return switch (payload) {
            case Payload.Text text -> Optional.of(Component.text(text.text()));
            case Payload.Sign sign -> signText(sign);
            case Payload.Item item -> Optional.empty();
            case Payload.Inventory inventory -> Optional.empty();
            case Payload.Entity entity -> Optional.empty();
            case Payload.EntityRef ref -> Optional.empty();
            case Payload.EntityInfo info -> Optional.empty();
            case Payload.Snapshot snapshot -> snapshot.detail().isBlank() ? Optional.empty()
                    : Optional.of(Component.text(snapshot.detail()));
            case Payload.VirtualItem virtual -> Optional.of(Component.text(virtual.container()));
        };
    }

    /** The event's payload, or empty when it has none or the stored bytes cannot be decoded. */
    private static @NotNull Optional<Payload> payload(@NotNull StoredEvent event) {
        try {
            return event.payload();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private @NotNull String template(@NotNull StoredEvent event) {
        return switch (event.action()) {
            case BLOCK_BREAK -> actions.getBlockBreak();
            case BLOCK_PLACE -> actions.getBlockPlace();
            case BLOCK_CHANGE -> actions.getBlockChange();
            case SIGN_EDIT -> actions.getSignEdit();
            case INTERACT -> actions.getInteract();
            case BLOCK_GROW -> actions.getBlockGrow();
            case CONTAINER_DEPOSIT -> actions.getContainerDeposit();
            case CONTAINER_WITHDRAW -> actions.getContainerWithdraw();
            case VIRTUAL_DEPOSIT -> actions.getVirtualDeposit();
            case VIRTUAL_WITHDRAW -> actions.getVirtualWithdraw();
            case ITEM_DROP -> actions.getItemDrop();
            case ITEM_PICKUP -> actions.getItemPickup();
            case ITEM_CRAFT -> actions.getItemCraft();
            case ITEM_THROW -> actions.getItemThrow();
            case ITEM_BREAK -> actions.getItemBreak();
            case ITEM_TRADE -> actions.getItemTrade();
            case ENTITY_KILL -> actions.getEntityKill();
            case ENTITY_SPAWN -> actions.getEntitySpawn();
            case ENTITY_REMOVE -> actions.getEntityRemove();
            case ENTITY_SHEAR -> actions.getEntityShear();
            case ENTITY_NAME -> actions.getEntityName();
            case ENTITY_LEASH -> actions.getEntityLeash();
            case ENTITY_UNLEASH -> actions.getEntityUnleash();
            case ENTITY_TAME -> actions.getEntityTame();
            case ENTITY_DYE -> actions.getEntityDye();
            case CHAT -> actions.getChat();
            case COMMAND -> actions.getCommand();
            case BOOK_EDIT -> actions.getBookEdit();
            case GAMEMODE_CHANGE -> actions.getGamemodeChange();
            case JOIN -> actions.getJoin();
            case QUIT -> actions.getQuit();
            case SNAPSHOT_JOIN -> actions.getSnapshotJoin();
            case SNAPSHOT_QUIT -> actions.getSnapshotQuit();
            case SNAPSHOT_TELEPORT -> actions.getSnapshotTeleport();
            case SNAPSHOT_DEATH -> actions.getSnapshotDeath();
        };
    }

    private @NotNull String date(@NotNull Instant at) {
        return LocalDateTime.ofInstant(at, zone).truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }

    private static @NotNull Optional<Component> signText(@NotNull Payload.Sign sign) {
        SignSides before = sign.before();
        SignSides after = sign.after();
        boolean front = !before.front().equals(after.front());
        boolean back = !before.back().equals(after.back());
        List<String> lines = new ArrayList<>();
        if (front || !back) {
            lines.addAll(after.front());
        }
        if (back || !front) {
            lines.addAll(after.back());
        }
        List<Component> shown = new ArrayList<>();
        for (String line : lines) {
            Component component = signLine(line);
            if (!PlainTextComponentSerializer.plainText().serialize(component).isBlank()) {
                shown.add(component);
            }
        }
        return shown.isEmpty() ? Optional.empty() : Optional.of(Component.join(JoinConfiguration.spaces(), shown));
    }

    private static @NotNull Component signLine(@NotNull String json) {
        try {
            return GsonComponentSerializer.gson().deserialize(json);
        } catch (RuntimeException e) {
            return Component.text(json);
        }
    }

    /**
     * What a line shows of an entity.
     *
     * @param name      a player's name or a custom name, or {@code null}
     * @param uuid      the entity's UUID, or {@code null} when not kept
     * @param maxHealth its maximum health, or 0 when unknown
     */
    private record EntityShown(@Nullable String name, @Nullable UUID uuid, double maxHealth) {

        private static final EntityShown NONE = new EntityShown(null, null, 0);
    }

    /**
     * A plain value that also works inside tag arguments ({@code <click:run_command:'/tp <x>'>}): parsed
     * placeholders are substituted before the template is read, and escaping keeps the value literal.
     */
    private static @NotNull TagResolver.Single literal(@NotNull String key, @NotNull String value) {
        return Placeholder.parsed(key, MiniMessage.miniMessage().escapeTags(value));
    }
}
