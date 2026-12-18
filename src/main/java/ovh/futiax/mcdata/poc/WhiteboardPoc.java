package ovh.futiax.mcdata.poc;

import ovh.futiax.mcdata.Lang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.util.Vector;
import ovh.futiax.mcdata.McData;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// POC "whiteboard" : tableau blanc collaboratif de 64x48 pixels, 16 couleurs, pose en 3D devant le
// joueur. Un seul tableau partage par tous les joueurs qui ont active le POC. Le post-effect
// mcdata_whiteboard intersecte chaque rayon de camera avec le plan du tableau (occlusion par le
// depth buffer) et dessine aussi la palette et le curseur.
//
// Payload (valeurs 16 bits) :
//   0..2   centre du tableau - yeux (signe, 1/256 bloc)
//   3..5   axe droit, 6..8 axe haut (signe, 1/16384)
//   9, 10  demi-largeur, demi-hauteur (1/256 bloc)
//   11     couleur | outil << 4 | taille du pinceau << 8
//   12     point de depart en attente de la baguette (x | y << 8), 0xFFFF = aucun
//   13+    pixels, 4 par valeur (4 bits chacun), index y * 64 + x
public final class WhiteboardPoc implements Poc, PocCommands, Listener {

    public static final String EFFECT = "minecraft:mcdata_whiteboard";
    public static final int WIDTH = 64;
    public static final int HEIGHT = 48;
    private static final double HALF_W = 2.0;
    private static final double HALF_H = 1.5;
    private static final double DISTANCE = 4.0;
    private static final long STROKE_JOIN_MS = 350;
    private static final List<String> COLOR_NAMES = List.of("white", "black", "red", "green", "blue", "yellow",
            "cyan", "magenta", "orange", "purple", "pink", "lime", "gray", "brown", "navy", "lightblue");
    private static final List<String> COLOR_LABELS = List.of("blanc", "noir", "rouge", "vert", "bleu", "jaune",
            "cyan", "magenta", "orange", "violet", "rose", "vert clair", "gris", "marron", "bleu marine", "bleu clair");

    private final McData plugin;
    private final Set<UUID> viewers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Brush> brushes = new ConcurrentHashMap<>();
    private final byte[] canvas = new byte[WIDTH * HEIGHT];
    private Location boardCenter;
    private Vector boardRight = new Vector(1, 0, 0);
    private Vector boardUp = new Vector(0, 1, 0);
    private Vector boardNormal = new Vector(0, 0, 1);

    // Outils prets a l'emploi, donnes quand un joueur du POC s'approche du tableau et repris quand
    // il s'eloigne. Portee d'interaction avec les entites ramenee a 0 en main : sinon le client vise
    // les cadres invisibles de la balise (autour des yeux) et envoie un clic sur entite au lieu d'un
    // clic dans le vide, et le serveur ne voit jamais le clic sur une partie du tableau.
    private static final double TOOLS_RADIUS = 10.0;
    private static final Material[] TOOL_ITEMS = {Material.STICK, Material.BRUSH, Material.BUCKET,
            Material.WATER_BUCKET, Material.BREEZE_ROD};
    private static final String[][] TOOL_TEXT = {
            {"Bâton : pixel", "Clic droit : un pixel. Clic gauche : gomme.",
                    "Stick: pixel", "Right-click: one pixel. Left-click: erase."},
            {"Brosse : disque", "Clic droit : disque de rayon 3. Clic gauche : gomme.",
                    "Brush: disc", "Right-click: disc of radius 3. Left-click: erase."},
            {"Seau : remplissage", "Clic droit : remplit la zone de même couleur.",
                    "Bucket: fill", "Right-click: fills the same-color area."},
            {"Seau d'eau : tout effacer", "Clic droit : remet le tableau à blanc.",
                    "Water bucket: clear all", "Right-click: wipes the board clean."},
            {"Baguette : trait", "Clic droit : départ, puis arrivée. Clic gauche : annule.",
                    "Breeze rod: line", "Right-click: start, then end. Left-click: cancel."}};
    private final NamespacedKey toolKey;
    private final NamespacedKey reachKey;
    private final Set<UUID> equipped = ConcurrentHashMap.newKeySet();

    public WhiteboardPoc(McData plugin) {
        this.plugin = plugin;
        this.toolKey = new NamespacedKey(plugin, "whiteboard_tool");
        this.reachKey = new NamespacedKey(plugin, "whiteboard_no_entity_reach");
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::updateTools, 20L, 10L);
    }

    // Donne ou reprend les outils selon la distance au tableau (toutes les 10 ticks).
    private void updateTools() {
        for (UUID id : viewers) {
            Player p = plugin.getServer().getPlayer(id);
            if (p == null) {
                continue;
            }
            boolean near = boardCenter != null && p.getWorld().equals(boardCenter.getWorld())
                    && p.getEyeLocation().distanceSquared(boardCenter) <= TOOLS_RADIUS * TOOLS_RADIUS;
            if (near && equipped.add(id)) {
                giveTools(p);
            } else if (!near && equipped.remove(id)) {
                removeTools(p);
            }
        }
    }

    private void giveTools(Player p) {
        PlayerInventory inv = p.getInventory();
        boolean full = false;
        for (int i = 0; i < TOOL_ITEMS.length; i++) {
            if (findTool(inv, TOOL_ITEMS[i]) >= 0) {
                continue;
            }
            if (!inv.addItem(makeTool(i)).isEmpty()) {
                full = true;
            }
        }
        p.sendActionBar(Component.text(full ? Lang.t("Tableau : inventaire plein, certains outils manquent", "Whiteboard: inventory full, some tools are missing")
                : Lang.t("Tableau : outils dans l'inventaire (repris en vous éloignant)", "Whiteboard: tools in your inventory (taken back when you walk away)")));
    }

    private void removeTools(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isTool(contents[i])) {
                inv.setItem(i, null);
            }
        }
        if (isTool(p.getItemOnCursor())) {
            p.setItemOnCursor(null);
        }
    }

    private int findTool(PlayerInventory inv, Material m) {
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (contents[i] != null && contents[i].getType() == m && isTool(contents[i])) {
                return i;
            }
        }
        return -1;
    }

    private ItemStack makeTool(int i) {
        ItemStack item = new ItemStack(TOOL_ITEMS[i]);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(TOOL_TEXT[i][Lang.english() ? 2 : 0], net.kyori.adventure.text.format.NamedTextColor.AQUA)
                .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        meta.lore(List.of(Component.text(TOOL_TEXT[i][Lang.english() ? 3 : 1], net.kyori.adventure.text.format.NamedTextColor.GRAY),
                Component.text(Lang.t("F : couleur suivante (accroupi : précédente)", "F: next color (sneak: previous)"),
                        net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY)));
        meta.addAttributeModifier(Attribute.ENTITY_INTERACTION_RANGE, new AttributeModifier(reachKey, -64.0,
                AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND));
        meta.setMaxStackSize(1);
        meta.getPersistentDataContainer().set(toolKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isTool(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(toolKey, PersistentDataType.BYTE);
    }

    // Les outils ne quittent pas le joueur : ni jetes, ni ranges dans un coffre, ni laisses a la mort.
    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (isTool(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getType() == InventoryType.CRAFTING) {
            return;
        }
        boolean hotbarSwap = event.getHotbarButton() >= 0
                && isTool(event.getWhoClicked().getInventory().getItem(event.getHotbarButton()));
        if (isTool(event.getCurrentItem()) || isTool(event.getCursor()) || hotbarSwap) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getType() != InventoryType.CRAFTING && isTool(event.getOldCursor())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        event.getDrops().removeIf(this::isTool);
        equipped.remove(event.getEntity().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (equipped.remove(event.getPlayer().getUniqueId())) {
            removeTools(event.getPlayer());
        }
    }

    @Override
    public String name() {
        return "whiteboard";
    }

    @Override
    public String postEffect() {
        return EFFECT;
    }

    @Override
    public String description() {
        return Lang.t("Tableau blanc collaboratif 3D (64x48, 16 couleurs) : visez le tableau et faites clic droit pour dessiner.", "Collaborative 3D whiteboard (64x48, 16 colors): aim at the board and right-click to draw.");
    }

    @Override
    public void start(Player player) {
        if (viewers.contains(player.getUniqueId())) {
            return;
        }
        plugin.getPocRegistry().stopAll(player);
        viewers.add(player.getUniqueId());
        brushes.computeIfAbsent(player.getUniqueId(), k -> new Brush());
        if (boardCenter == null || !player.getWorld().equals(boardCenter.getWorld())) {
            placeInFrontOf(player);
        }
        plugin.getChannel().addFeed(player, name(), counter -> encodePayload(player));
        plugin.getPostEffects().apply(player, EFFECT);
        player.sendMessage(Lang.t("[MCDATA] Tableau activé. Un objet en main : clic droit pour dessiner, clic gauche pour gommer, "
                + "F pour changer de couleur (accroupi + F : précédente). Bâton : pixel, brosse : disque, "
                + "seau : remplissage, seau d'eau : tout effacer, baguette de breeze : trait en deux clics. "
                + "Commandes : /mcdata whiteboard place | color <nom|0-15> | size <1-3> | clear", "[MCDATA] Whiteboard on. Item in hand: right-click to draw, left-click to erase, "
                + "F to change color (sneak + F: previous). Stick: pixel, brush: disc, "
                + "bucket: fill, water bucket: clear all, breeze rod: line in two clicks. "
                + "Commands: /mcdata whiteboard place | color <name|0-15> | size <1-3> | clear"));
    }

    @Override
    public void stop(Player player) {
        if (!viewers.remove(player.getUniqueId())) {
            return;
        }
        plugin.getChannel().removeFeed(player, name());
        plugin.getPostEffects().clear(player);
        if (equipped.remove(player.getUniqueId())) {
            removeTools(player);
        }
        player.sendMessage(Lang.t("[MCDATA] Tableau arrêté.", "[MCDATA] Whiteboard stopped."));
    }

    @Override
    public boolean isRunning(Player player) {
        return viewers.contains(player.getUniqueId());
    }

    @Override
    public boolean onSubCommand(Player player, String label, String[] args) {
        switch (args[1].toLowerCase()) {
            case "place" -> {
                placeInFrontOf(player);
                if (!isRunning(player)) {
                    start(player);
                }
                player.sendMessage(Lang.t("[MCDATA] Tableau placé devant vous.", "[MCDATA] Whiteboard placed in front of you."));
            }
            case "color" -> {
                if (args.length < 3) {
                    player.sendMessage(Lang.t("[MCDATA] Usage : /" + label + " whiteboard color <nom|0-15>", "[MCDATA] Usage: /" + label + " whiteboard color <name|0-15>"));
                } else {
                    setColor(player, args[2]);
                }
            }
            case "size" -> {
                if (args.length < 3) {
                    player.sendMessage(Lang.t("[MCDATA] Usage : /" + label + " whiteboard size <1|2|3>", "[MCDATA] Usage: /" + label + " whiteboard size <1|2|3>"));
                } else {
                    try {
                        setSize(player, Integer.parseInt(args[2]));
                    } catch (NumberFormatException e) {
                        player.sendMessage(Lang.t("[MCDATA] Taille invalide : " + args[2], "[MCDATA] Invalid size: " + args[2]));
                    }
                }
            }
            case "clear" -> {
                clearCanvas();
                player.sendMessage(Lang.t("[MCDATA] Tableau effacé.", "[MCDATA] Whiteboard cleared."));
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public List<String> tabComplete(String[] args) {
        if (args.length == 2) {
            return List.of("on", "off", "place", "color", "size", "clear");
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("color")) {
            return COLOR_NAMES;
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("size")) {
            return List.of("1", "2", "3");
        }
        return List.of();
    }

    // Tableau vertical a DISTANCE blocs devant les yeux, face au joueur.
    public void placeInFrontOf(Player player) {
        Location eye = player.getEyeLocation();
        double yawRad = Math.toRadians(eye.getYaw());
        Vector fwd = new Vector(-Math.sin(yawRad), 0, Math.cos(yawRad)).normalize();
        Vector up = new Vector(0, 1, 0);
        Vector right = fwd.clone().crossProduct(up).normalize();
        boardCenter = eye.clone().add(fwd.clone().multiply(DISTANCE));
        boardRight = right;
        boardUp = up;
        boardNormal = right.clone().crossProduct(up).normalize();
    }

    public void clearCanvas() {
        synchronized (canvas) {
            Arrays.fill(canvas, (byte) 0);
        }
    }

    public void setColor(Player player, String arg) {
        int parsed = parseColor(arg);
        if (parsed < 0) {
            player.sendMessage(Lang.t("[MCDATA] Couleur inconnue : " + arg + " (0..15 ou " + String.join(", ", COLOR_NAMES) + ")", "[MCDATA] Unknown color: " + arg + " (0..15 or " + String.join(", ", COLOR_NAMES) + ")"));
            return;
        }
        brushes.computeIfAbsent(player.getUniqueId(), k -> new Brush()).color = parsed;
        player.sendMessage(Lang.t("[MCDATA] Tableau : couleur " + COLOR_NAMES.get(parsed) + " (" + parsed + ").", "[MCDATA] Whiteboard: color " + COLOR_NAMES.get(parsed) + " (" + parsed + ")."));
    }

    public void setSize(Player player, int size) {
        Brush b = brushes.computeIfAbsent(player.getUniqueId(), k -> new Brush());
        b.size = Math.max(1, Math.min(3, size));
        player.sendMessage(Lang.t("[MCDATA] Tableau : pinceau taille " + b.size + ".", "[MCDATA] Whiteboard: brush size " + b.size + "."));
    }

    // Outils, selon l'objet tenu en main principale (codes envoyes au shader pour le curseur).
    private static final int TOOL_SQUARE = 0, TOOL_PIXEL = 1, TOOL_DISC = 2, TOOL_FILL = 3, TOOL_CLEAR = 4,
            TOOL_LINE = 5;
    private static final int DISC_RADIUS = 3;
    private static final long LINE_MIN_GAP_MS = 300;

    static int toolFor(Material m) {
        return switch (m) {
            case STICK -> TOOL_PIXEL;
            case BRUSH -> TOOL_DISC;
            case BUCKET -> TOOL_FILL;
            case WATER_BUCKET -> TOOL_CLEAR;
            case BREEZE_ROD -> TOOL_LINE;
            default -> TOOL_SQUARE;
        };
    }

    // Le client n'envoie rien sur un clic droit dans le vide main vide : il faut un objet en main.
    //   baton : un pixel ; brosse : disque de rayon 3 ; seau vide : remplit la zone connexe de meme
    //   couleur ; seau d'eau : remet tout le tableau a blanc ; baguette de breeze : 1er clic = depart,
    //   2e clic = trait. Autre objet : pinceau carre (/mcdata whiteboard size). Clic gauche = gomme
    //   avec la forme de l'outil (et annule le depart en attente de la baguette).
    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!viewers.contains(player.getUniqueId()) || boardCenter == null
                || !player.getWorld().equals(boardCenter.getWorld())) {
            return;
        }
        // Le clic droit arrive aussi pour la main secondaire : un seul traitement par clic.
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            int[] offHit = raycastBoard(player);
            if (offHit != null) {
                event.setCancelled(true);
            }
            return;
        }
        Action act = event.getAction();
        boolean draw = act == Action.RIGHT_CLICK_AIR || act == Action.RIGHT_CLICK_BLOCK;
        boolean erase = act == Action.LEFT_CLICK_AIR || act == Action.LEFT_CLICK_BLOCK;
        if (!draw && !erase) {
            return;
        }
        int[] hit = raycastBoard(player);
        if (hit == null) {
            // Les outils du tableau ne servent qu'au tableau (pas d'eau versee a cote, par exemple)
            if (isTool(event.getItem())) {
                event.setCancelled(true);
            }
            return;
        }
        event.setCancelled(true);
        Brush b = brushes.computeIfAbsent(player.getUniqueId(), k -> new Brush());
        int tool = toolFor(player.getInventory().getItemInMainHand().getType());
        int paintColor = erase ? 0 : b.color;
        long now = System.currentTimeMillis();

        if (!erase && tool == TOOL_CLEAR) {
            clearCanvas();
            player.sendActionBar(Component.text(Lang.t("Tableau : remis à blanc", "Whiteboard: wiped clean")));
            return;
        }
        if (!erase && tool == TOOL_FILL) {
            floodFill(hit[0], hit[1], paintColor);
            return;
        }
        if (tool == TOOL_LINE) {
            if (erase) {
                if (b.lineX >= 0) {
                    b.lineX = -1;
                    player.sendActionBar(Component.text(Lang.t("Tableau : trait annulé", "Whiteboard: line cancelled")));
                }
                return;
            }
            if (b.lineX < 0) {
                b.lineX = hit[0];
                b.lineY = hit[1];
                b.lineSetMs = now;
                player.sendActionBar(Component.text(Lang.t("Tableau : départ posé, clic droit sur l'arrivée", "Whiteboard: start set, right-click the end point")));
            } else if (now - b.lineSetMs >= LINE_MIN_GAP_MS && (hit[0] != b.lineX || hit[1] != b.lineY)) {
                // Clic maintenu : la repetition du client ne trace rien tant que la visee n'a pas bouge
                drawLine(b.lineX, b.lineY, hit[0], hit[1], paintColor, 1, false);
                b.lineX = -1;
            }
            return;
        }

        int size = tool == TOOL_PIXEL ? 1 : tool == TOOL_DISC ? DISC_RADIUS : b.size;
        boolean disc = tool == TOOL_DISC;
        if (b.lastX >= 0 && now - b.lastStrokeMs < STROKE_JOIN_MS) {
            drawLine(b.lastX, b.lastY, hit[0], hit[1], paintColor, size, disc);
        } else {
            paint(hit[0], hit[1], paintColor, size, disc);
        }
        b.lastX = hit[0];
        b.lastY = hit[1];
        b.lastStrokeMs = now;
    }

    // Remplissage 4-connexe de la zone de meme couleur que le pixel vise.
    private void floodFill(int x0, int y0, int color) {
        synchronized (canvas) {
            int target = canvas[y0 * WIDTH + x0];
            if (target == (byte) (color & 0xF)) {
                return;
            }
            int[] stack = new int[WIDTH * HEIGHT];
            int sp = 0;
            stack[sp++] = y0 * WIDTH + x0;
            canvas[y0 * WIDTH + x0] = (byte) (color & 0xF);
            while (sp > 0) {
                int i = stack[--sp];
                int x = i % WIDTH, y = i / WIDTH;
                int[] next = {x > 0 ? i - 1 : -1, x < WIDTH - 1 ? i + 1 : -1,
                        y > 0 ? i - WIDTH : -1, y < HEIGHT - 1 ? i + WIDTH : -1};
                for (int j : next) {
                    if (j >= 0 && canvas[j] == target) {
                        canvas[j] = (byte) (color & 0xF);
                        stack[sp++] = j;
                    }
                }
            }
        }
    }

    // Touche F (echange de main) : couleur suivante, accroupi + F : precedente. Le blanc (0) est le
    // fond, la gomme reste le clic gauche, donc le cycle passe par 1..15.
    @EventHandler(ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (!viewers.contains(player.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        Brush b = brushes.computeIfAbsent(player.getUniqueId(), k -> new Brush());
        int step = player.isSneaking() ? -1 : 1;
        int c = b.color < 1 ? 1 : b.color;
        b.color = Math.floorMod(c - 1 + step, 15) + 1;
        player.sendActionBar(Component.text(Lang.t("Tableau : " + COLOR_LABELS.get(b.color) + " (" + b.color + ")", "Whiteboard: " + COLOR_NAMES.get(b.color) + " (" + b.color + ")")));
    }

    // Pixel du tableau vise par le joueur, ou null. Meme repere que le shader.
    private int[] raycastBoard(Player player) {
        Location eye = player.getEyeLocation();
        Vector ro = eye.toVector();
        Vector rd = eye.getDirection().normalize();
        Vector center = boardCenter.toVector();
        double denom = rd.dot(boardNormal);
        if (Math.abs(denom) < 1e-4) {
            return null;
        }
        double t = center.clone().subtract(ro).dot(boardNormal) / denom;
        if (t < 0.2 || t > 24.0) {
            return null;
        }
        Vector hit = ro.add(rd.multiply(t)).subtract(center);
        double u = hit.dot(boardRight);
        double v = hit.dot(boardUp);
        if (Math.abs(u) > HALF_W || Math.abs(v) > HALF_H) {
            return null;
        }
        double fu = u / HALF_W * 0.5 + 0.5;
        double fv = 0.5 - v / HALF_H * 0.5;
        int px = Math.max(0, Math.min(WIDTH - 1, (int) Math.floor(fu * WIDTH)));
        int py = Math.max(0, Math.min(HEIGHT - 1, (int) Math.floor(fv * HEIGHT)));
        return new int[]{px, py};
    }

    // Bresenham entre deux points du trait.
    private void drawLine(int x0, int y0, int x1, int y1, int color, int size, boolean disc) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        while (true) {
            paint(x0, y0, color, size, disc);
            if (x0 == x1 && y0 == y1) {
                return;
            }
            int e2 = 2 * err;
            if (e2 > -dy) {
                err -= dy;
                x0 += sx;
            }
            if (e2 < dx) {
                err += dx;
                y0 += sy;
            }
        }
    }

    private void paint(int cx, int cy, int color, int size, boolean disc) {
        if (disc) {
            paintDisc(cx, cy, color, size);
        } else {
            paintDot(cx, cy, color, size);
        }
    }

    // Disque de rayon r pixels (distance euclidienne, centre du pixel vise).
    private void paintDisc(int cx, int cy, int color, int r) {
        synchronized (canvas) {
            for (int y = Math.max(0, cy - r); y <= Math.min(HEIGHT - 1, cy + r); y++) {
                for (int x = Math.max(0, cx - r); x <= Math.min(WIDTH - 1, cx + r); x++) {
                    int dx = x - cx, dy = y - cy;
                    if (dx * dx + dy * dy <= r * r + r) {
                        canvas[y * WIDTH + x] = (byte) (color & 0xF);
                    }
                }
            }
        }
    }

    private void paintDot(int cx, int cy, int color, int size) {
        int r = size - 1;
        synchronized (canvas) {
            for (int y = Math.max(0, cy - r); y <= Math.min(HEIGHT - 1, cy + r); y++) {
                for (int x = Math.max(0, cx - r); x <= Math.min(WIDTH - 1, cx + r); x++) {
                    canvas[y * WIDTH + x] = (byte) (color & 0xF);
                }
            }
        }
    }

    private int[] encodePayload(Player player) {
        int[] out = new int[13 + WIDTH * HEIGHT / 4];
        Location center = boardCenter;
        if (center == null) {
            return out;
        }
        Location eye = player.getEyeLocation();
        out[0] = toI16(center.getX() - eye.getX(), 256.0);
        out[1] = toI16(center.getY() - eye.getY(), 256.0);
        out[2] = toI16(center.getZ() - eye.getZ(), 256.0);
        out[3] = toI16(boardRight.getX(), 16384.0);
        out[4] = toI16(boardRight.getY(), 16384.0);
        out[5] = toI16(boardRight.getZ(), 16384.0);
        out[6] = toI16(boardUp.getX(), 16384.0);
        out[7] = toI16(boardUp.getY(), 16384.0);
        out[8] = toI16(boardUp.getZ(), 16384.0);
        out[9] = (int) Math.round(HALF_W * 256.0);
        out[10] = (int) Math.round(HALF_H * 256.0);
        Brush b = brushes.getOrDefault(player.getUniqueId(), new Brush());
        int tool = toolFor(player.getInventory().getItemInMainHand().getType());
        out[11] = (b.color & 0xF) | (tool & 0xF) << 4 | (b.size & 0xF) << 8;
        out[12] = tool == TOOL_LINE && b.lineX >= 0 ? (b.lineX & 0xFF) | (b.lineY & 0xFF) << 8 : 0xFFFF;
        synchronized (canvas) {
            for (int i = 0; i < canvas.length; i += 4) {
                out[13 + (i >> 2)] = (canvas[i] & 0xF) | (canvas[i + 1] & 0xF) << 4
                        | (canvas[i + 2] & 0xF) << 8 | (canvas[i + 3] & 0xF) << 12;
            }
        }
        return out;
    }

    private static int parseColor(String s) {
        String low = s.toLowerCase();
        if (low.equals("erase") || low.equals("eraser")) {
            return 0;
        }
        int named = COLOR_NAMES.indexOf(low);
        if (named >= 0) {
            return named;
        }
        try {
            int i = Integer.parseInt(low);
            return i >= 0 && i < 16 ? i : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int toI16(double v, double scale) {
        int q = (int) Math.round(v * scale);
        return Math.max(-32768, Math.min(32767, q)) & 0xFFFF;
    }

    private static final class Brush {
        int color = 1;
        int size = 1;
        int lastX = -1;
        int lastY = -1;
        long lastStrokeMs = 0;
        volatile int lineX = -1;
        volatile int lineY = -1;
        long lineSetMs = 0;
    }
}
