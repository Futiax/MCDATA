package ovh.futiax.mcdata.poc;

import ovh.futiax.mcdata.Lang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import ovh.futiax.mcdata.McData;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// POC "holo" : schema holographique 3D (facon Litematica, sans mod). Le serveur envoie la grille de
// voxels (16x16x16 max, 4 bits par voxel) et sa position relative aux yeux ; le post-effect
// mcdata_holo la traverse en DDA et la compose avec le depth buffer. Chaque voxel est compare au
// monde reel : 14 = bon bloc pose, 13 = mauvais bloc, sinon code couleur du bloc a poser.
//
// Payload (valeurs 16 bits) :
//   0..2  origine du schema - yeux (x, y, z), signe, 1/256 de bloc
//   3     sx | sy << 8        4  sz | couche affichee << 8 (255 = toutes)
//   5     blocs corrects      6  blocs au total            7  drapeaux (bit 0 = x-ray)
//   8+    voxels, 4 par valeur, index (y * sz + z) * sx + x
public final class HoloPoc implements Poc, PocCommands {

    public static final String EFFECT = "minecraft:mcdata_holo";
    private static final int MAX_DIM = 16;
    private static final int ALL_LAYERS = 255;
    private static final int CODE_WRONG = 13;
    private static final int CODE_OK = 14;
    private static final List<String> PRESETS = List.of("house", "tower", "arch", "sphere");

    private final McData plugin;
    private final Map<UUID, PlayerState> states = new ConcurrentHashMap<>();

    public HoloPoc(McData plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "holo";
    }

    @Override
    public String postEffect() {
        return EFFECT;
    }

    @Override
    public String description() {
        return Lang.t("Schémas holographiques 3D (Litematica sans mod), avec vérification des blocs posés.", "3D holographic schematics (Litematica without a mod), with placed-block checking.");
    }

    @Override
    public void start(Player player) {
        if (states.containsKey(player.getUniqueId())) {
            return;
        }
        plugin.getPocRegistry().stopAll(player);
        PlayerState st = new PlayerState();
        st.schematic = buildPreset("house");
        st.origin = defaultOrigin(player, st.schematic);
        states.put(player.getUniqueId(), st);
        plugin.getChannel().addFeed(player, name(), counter -> encodePayload(player, st));
        plugin.getPostEffects().apply(player, EFFECT);
        player.sendMessage(Lang.t("[MCDATA] Holo activé (modèle house, " + st.schematic.totalBlocks()
                + " blocs). Commandes : /mcdata holo preset <house|tower|arch|sphere>, copy [rayon], here, layer <all|y>, xray.", "[MCDATA] Holo enabled (model house, " + st.schematic.totalBlocks()
                + " blocks). Commands: /mcdata holo preset <house|tower|arch|sphere>, copy [radius], here, layer <all|y>, xray."));
    }

    @Override
    public void stop(Player player) {
        if (states.remove(player.getUniqueId()) == null) {
            return;
        }
        plugin.getChannel().removeFeed(player, name());
        plugin.getPostEffects().clear(player);
        player.sendMessage(Lang.t("[MCDATA] Holo arrêté.", "[MCDATA] Holo stopped."));
    }

    @Override
    public boolean isRunning(Player player) {
        return states.containsKey(player.getUniqueId());
    }

    @Override
    public boolean onSubCommand(Player player, String label, String[] args) {
        switch (args[1].toLowerCase()) {
            case "preset" -> {
                if (args.length < 3) {
                    player.sendMessage(Lang.t("[MCDATA] Usage : /" + label + " holo preset <house|tower|arch|sphere>", "[MCDATA] Usage: /" + label + " holo preset <house|tower|arch|sphere>"));
                } else {
                    setPreset(player, args[2]);
                }
            }
            case "here" -> anchorHere(player);
            case "layer" -> {
                if (args.length < 3) {
                    player.sendMessage(Lang.t("[MCDATA] Usage : /" + label + " holo layer <all|0..15>", "[MCDATA] Usage: /" + label + " holo layer <all|0..15>"));
                } else {
                    setLayer(player, args[2]);
                }
            }
            case "xray" -> toggleXray(player);
            case "copy" -> {
                int r = 4;
                if (args.length >= 3) {
                    try {
                        r = Integer.parseInt(args[2]);
                    } catch (NumberFormatException e) {
                        player.sendMessage(Lang.t("[MCDATA] Rayon invalide : " + args[2], "[MCDATA] Invalid radius: " + args[2]));
                        return true;
                    }
                }
                copyAround(player, r);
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
            return List.of("on", "off", "preset", "here", "copy", "layer", "xray");
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("preset")) {
            return PRESETS;
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("layer")) {
            return List.of("all", "0", "1", "2", "3");
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("copy")) {
            return List.of("2", "4", "7");
        }
        return List.of();
    }

    // Demarre le POC au besoin et renvoie l'etat du joueur.
    private PlayerState ensure(Player player) {
        if (!isRunning(player)) {
            start(player);
        }
        return states.get(player.getUniqueId());
    }

    public void setPreset(Player player, String presetName) {
        Schematic sc = buildPreset(presetName);
        if (sc == null) {
            player.sendMessage(Lang.t("[MCDATA] Modèle inconnu : " + presetName + " (house, tower, arch, sphere).", "[MCDATA] Unknown model: " + presetName + " (house, tower, arch, sphere)."));
            return;
        }
        PlayerState st = ensure(player);
        if (st == null) {
            return;
        }
        st.schematic = sc;
        st.origin = defaultOrigin(player, sc);
        st.layerY = ALL_LAYERS;
        player.sendMessage(Lang.t("[MCDATA] Holo : modèle '" + sc.name() + "' (" + sc.sx() + "x" + sc.sy() + "x" + sc.sz()
                + ", " + sc.totalBlocks() + " blocs) placé devant vous.", "[MCDATA] Holo: model '" + sc.name() + "' (" + sc.sx() + "x" + sc.sy() + "x" + sc.sz()
                + ", " + sc.totalBlocks() + " blocks) placed in front of you."));
    }

    public void anchorHere(Player player) {
        PlayerState st = ensure(player);
        if (st == null) {
            return;
        }
        st.origin = defaultOrigin(player, st.schematic);
        player.sendMessage(Lang.t("[MCDATA] Holo déplacé en " + st.origin.getBlockX() + " " + st.origin.getBlockY() + " "
                + st.origin.getBlockZ() + ".", "[MCDATA] Holo moved to " + st.origin.getBlockX() + " " + st.origin.getBlockY() + " "
                + st.origin.getBlockZ() + "."));
    }

    public void setLayer(Player player, String arg) {
        PlayerState st = states.get(player.getUniqueId());
        if (st == null) {
            player.sendMessage(Lang.t("[MCDATA] Activez d'abord /mcdata holo on.", "[MCDATA] Turn on /mcdata holo first."));
            return;
        }
        if (arg.equalsIgnoreCase("all")) {
            st.layerY = ALL_LAYERS;
            player.sendMessage(Lang.t("[MCDATA] Holo : toutes les couches affichées.", "[MCDATA] Holo: all layers shown."));
            return;
        }
        int maxY = st.schematic.sy() - 1;
        try {
            int y = Integer.parseInt(arg);
            if (y < 0 || y > maxY) {
                player.sendMessage(Lang.t("[MCDATA] Couche invalide (0.." + maxY + " ou all).", "[MCDATA] Invalid layer (0.." + maxY + " or all)."));
                return;
            }
            st.layerY = y;
            player.sendMessage(Lang.t("[MCDATA] Holo : couche Y=" + y + " affichée.", "[MCDATA] Holo: layer Y=" + y + " shown."));
        } catch (NumberFormatException e) {
            player.sendMessage(Lang.t("[MCDATA] Usage : /mcdata holo layer <all|0.." + maxY + ">", "[MCDATA] Usage: /mcdata holo layer <all|0.." + maxY + ">"));
        }
    }

    public void toggleXray(Player player) {
        PlayerState st = states.get(player.getUniqueId());
        if (st == null) {
            player.sendMessage(Lang.t("[MCDATA] Activez d'abord /mcdata holo on.", "[MCDATA] Turn on /mcdata holo first."));
            return;
        }
        st.xray = !st.xray;
        player.sendMessage(st.xray
                ? Lang.t("[MCDATA] Holo x-ray activé : les blocs cachés par le décor restent visibles.", "[MCDATA] Holo x-ray on: blocks hidden by the scenery stay visible.")
                : Lang.t("[MCDATA] Holo x-ray désactivé : le décor masque l'hologramme.", "[MCDATA] Holo x-ray off: the scenery hides the hologram."));
    }

    // Copie les blocs autour du joueur (cube de 2r+1, 16 de cote max) et les projette devant lui.
    public void copyAround(Player player, int radius) {
        int r = Math.max(1, Math.min(radius, (MAX_DIM - 1) / 2));
        int dim = Math.min(MAX_DIM, r * 2 + 1);
        Location base = player.getLocation().getBlock().getLocation().subtract(r, 0, r);
        World w = base.getWorld();
        if (w == null) {
            return;
        }
        Material[] blocks = new Material[dim * dim * dim];
        int count = 0;
        for (int y = 0; y < dim; y++) {
            for (int z = 0; z < dim; z++) {
                for (int x = 0; x < dim; x++) {
                    Material m = w.getBlockAt(base.getBlockX() + x, base.getBlockY() + y, base.getBlockZ() + z).getType();
                    if (!m.isAir()) {
                        blocks[(y * dim + z) * dim + x] = m;
                        count++;
                    }
                }
            }
        }
        if (count == 0) {
            player.sendMessage(Lang.t("[MCDATA] Aucun bloc trouvé dans un rayon de " + r + ".", "[MCDATA] No block found within a radius of " + r + "."));
            return;
        }
        PlayerState st = ensure(player);
        if (st == null) {
            return;
        }
        st.schematic = new Schematic("copy", dim, dim, dim, blocks, count);
        st.origin = defaultOrigin(player, st.schematic);
        st.layerY = ALL_LAYERS;
        player.sendMessage(Lang.t("[MCDATA] Holo : " + count + " blocs copiés (" + dim + "x" + dim + "x" + dim
                + ") et projetés devant vous.", "[MCDATA] Holo: " + count + " blocks copied (" + dim + "x" + dim + "x" + dim
                + ") and projected in front of you."));
    }

    // Devant le joueur, a une distance qui laisse voir tout le schema, pose au niveau de ses pieds.
    private static Location defaultOrigin(Player player, Schematic sc) {
        Location eye = player.getEyeLocation();
        double yawRad = Math.toRadians(eye.getYaw());
        double fx = -Math.sin(yawRad);
        double fz = Math.cos(yawRad);
        double dist = Math.max(4.0, Math.max(sc.sx(), sc.sz()) * 0.65 + 2.5);
        int ox = (int) Math.floor(eye.getX() + fx * dist - sc.sx() / 2.0);
        int oy = player.getLocation().getBlockY();
        int oz = (int) Math.floor(eye.getZ() + fz * dist - sc.sz() / 2.0);
        return new Location(player.getWorld(), ox, oy, oz);
    }

    private int[] encodePayload(Player player, PlayerState st) {
        Schematic sc = st.schematic;
        int sx = sc.sx(), sy = sc.sy(), sz = sc.sz();
        int[] out = new int[8 + (sx * sy * sz + 3) / 4];
        Location eye = player.getEyeLocation();
        Location orig = st.origin;
        World w = orig.getWorld();
        out[0] = toI16Fixed256(orig.getX() - eye.getX());
        out[1] = toI16Fixed256(orig.getY() - eye.getY());
        out[2] = toI16Fixed256(orig.getZ() - eye.getZ());
        out[3] = (sx & 0xFF) | (sy & 0xFF) << 8;
        out[4] = (sz & 0xFF) | (st.layerY & 0xFF) << 8;

        int matched = 0;
        int ox = orig.getBlockX(), oy = orig.getBlockY(), oz = orig.getBlockZ();
        boolean sameWorld = w != null && w.equals(player.getWorld());
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                for (int x = 0; x < sx; x++) {
                    int idx = (y * sz + z) * sx + x;
                    Material want = sc.blocks()[idx];
                    if (want == null) {
                        continue;
                    }
                    int code = materialToCode(want);
                    if (sameWorld) {
                        Material actual = w.getBlockAt(ox + x, oy + y, oz + z).getType();
                        if (actual == want) {
                            code = CODE_OK;
                            matched++;
                        } else if (!actual.isAir()) {
                            code = CODE_WRONG;
                        }
                    }
                    out[8 + (idx >> 2)] |= (code & 0xF) << ((idx & 3) * 4);
                }
            }
        }
        out[5] = matched & 0xFFFF;
        out[6] = sc.totalBlocks() & 0xFFFF;
        out[7] = st.xray ? 1 : 0;
        return out;
    }

    private static int toI16Fixed256(double v) {
        int q = (int) Math.round(v * 256.0);
        return Math.max(-32768, Math.min(32767, q)) & 0xFFFF;
    }

    // Famille de couleur du bloc (voir voxelColor dans mcdata_holo.fsh). Premier mot trouve gagne.
    private static int materialToCode(Material m) {
        String n = m.name();
        if (has(n, "GLASS", "ICE")) return 4;
        if (has(n, "LOG", "WOOD", "SPRUCE", "DARK_OAK")) return 3;
        if (has(n, "PLANK", "OAK", "BIRCH", "FENCE")) return 2;
        if (has(n, "BRICK", "TERRACOTTA", "RED")) return 5;
        if (has(n, "QUARTZ", "WHITE", "SNOW", "CALCITE")) return 6;
        if (has(n, "LEAVES", "GRASS", "MOSS", "GREEN")) return 7;
        if (has(n, "GOLD", "GLOW", "YELLOW", "LANTERN")) return 8;
        if (has(n, "LAPIS", "BLUE", "WATER")) return 9;
        if (has(n, "IRON", "PRISMARINE", "DIAMOND", "COPPER")) return 10;
        if (has(n, "PURPLE", "OBSIDIAN", "AMETHYST", "CRYING")) return 11;
        if (has(n, "STONE", "COBBLE", "ANDESITE", "DEEPSLATE")) return 1;
        return 12;
    }

    private static boolean has(String name, String... words) {
        for (String w : words) {
            if (name.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static Schematic buildPreset(String name) {
        return switch (name.toLowerCase()) {
            case "house" -> presetHouse();
            case "tower" -> presetTower();
            case "arch" -> presetArch();
            case "sphere" -> presetSphere();
            default -> null;
        };
    }

    // Petit outil de construction des modeles : grille + compteur.
    private static final class Grid {
        final int sx, sy, sz;
        final Material[] blocks;
        int count;

        Grid(int sx, int sy, int sz) {
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.blocks = new Material[sx * sy * sz];
        }

        void set(int x, int y, int z, Material m) {
            if (m != null) {
                blocks[(y * sz + z) * sx + x] = m;
                count++;
            }
        }

        Schematic build(String name) {
            return new Schematic(name, sx, sy, sz, blocks, count);
        }
    }

    private static Schematic presetHouse() {
        Grid g = new Grid(7, 6, 7);
        for (int y = 0; y < g.sy; y++) {
            for (int z = 0; z < g.sz; z++) {
                for (int x = 0; x < g.sx; x++) {
                    boolean borderX = x == 0 || x == g.sx - 1;
                    boolean borderZ = z == 0 || z == g.sz - 1;
                    Material m = null;
                    if (y == 0) {
                        m = borderX || borderZ ? Material.COBBLESTONE : Material.OAK_PLANKS;
                    } else if (y <= 3) {
                        if (borderX && borderZ) {
                            m = Material.OAK_LOG;
                        } else if (borderX || borderZ) {
                            if (z == 0 && x == 3 && y <= 2) {
                                m = null; // porte
                            } else if (y == 2 && (x == 3 || z == 3)) {
                                m = Material.GLASS;
                            } else {
                                m = Material.OAK_PLANKS;
                            }
                        }
                    } else if (y == 4) {
                        if (x >= 1 && x <= g.sx - 2 && z >= 1 && z <= g.sz - 2
                                && (x == 1 || x == g.sx - 2 || z == 1 || z == g.sz - 2)) {
                            m = Material.BRICKS;
                        }
                    } else if (x >= 2 && x <= g.sx - 3 && z >= 2 && z <= g.sz - 3) {
                        m = Material.BRICKS;
                    }
                    g.set(x, y, z, m);
                }
            }
        }
        return g.build("house");
    }

    private static Schematic presetTower() {
        Grid g = new Grid(5, 10, 5);
        for (int y = 0; y < g.sy; y++) {
            for (int z = 0; z < g.sz; z++) {
                for (int x = 0; x < g.sx; x++) {
                    boolean border = x == 0 || x == g.sx - 1 || z == 0 || z == g.sz - 1;
                    boolean corner = (x == 0 || x == g.sx - 1) && (z == 0 || z == g.sz - 1);
                    Material m = null;
                    if (y == 0) {
                        m = Material.STONE_BRICKS;
                    } else if (y < 8) {
                        if (corner) {
                            m = Material.COBBLESTONE;
                        } else if (border) {
                            if (z == 0 && x == 2 && y <= 2) {
                                m = null; // porte
                            } else if ((y == 4 || y == 6) && (x == 2 || z == 2)) {
                                m = Material.GLASS;
                            } else {
                                m = Material.STONE_BRICKS;
                            }
                        } else if (y == 7) {
                            m = Material.OAK_PLANKS;
                        }
                    } else if (y == 8) {
                        if (border) {
                            m = Material.STONE_BRICKS;
                        }
                    } else if (border && (x + z) % 2 == 0) {
                        m = Material.STONE_BRICKS; // creneaux
                    }
                    g.set(x, y, z, m);
                }
            }
        }
        return g.build("tower");
    }

    private static Schematic presetArch() {
        Grid g = new Grid(7, 7, 3);
        for (int y = 0; y < g.sy; y++) {
            for (int z = 0; z < g.sz; z++) {
                for (int x = 0; x < g.sx; x++) {
                    Material m = null;
                    if (y < 4 && (x <= 1 || x >= g.sx - 2)) {
                        m = z == 1 ? Material.OBSIDIAN : Material.STONE_BRICKS;
                    } else if (y == 4 && (x <= 2 || x >= g.sx - 3)) {
                        m = Material.STONE_BRICKS;
                    } else if (y == 5 && x >= 1 && x <= g.sx - 2) {
                        m = x == 3 && z == 1 ? Material.GOLD_BLOCK : Material.STONE_BRICKS;
                    } else if (y == 6 && x >= 2 && x <= g.sx - 3 && z == 1) {
                        m = Material.GLOWSTONE;
                    }
                    g.set(x, y, z, m);
                }
            }
        }
        return g.build("arch");
    }

    private static Schematic presetSphere() {
        Grid g = new Grid(9, 9, 9);
        double c = (g.sx - 1) / 2.0;
        for (int y = 0; y < g.sy; y++) {
            for (int z = 0; z < g.sz; z++) {
                for (int x = 0; x < g.sx; x++) {
                    double d = Math.sqrt((x - c) * (x - c) + (y - c) * (y - c) + (z - c) * (z - c));
                    if (d >= 3.2 && d <= 4.2) {
                        g.set(x, y, z, y == 4 ? Material.GLOWSTONE : Material.GLASS);
                    }
                }
            }
        }
        return g.build("sphere");
    }

    private static final class PlayerState {
        Schematic schematic;
        Location origin;
        int layerY = ALL_LAYERS;
        // Desactive par defaut : le premier /mcdata holo xray l'active (avant : l'inverse).
        boolean xray = false;
    }

    private record Schematic(String name, int sx, int sy, int sz, Material[] blocks, int totalBlocks) {}
}
