package ovh.futiax.mcdata.poc;

import ovh.futiax.mcdata.Lang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import ovh.futiax.mcdata.McData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// POC "sonar" : une onde part du joueur et balaye la geometrie (depth buffer), puis des marqueurs 3D
// montrent joueurs, mobs et minerais proches, meme a travers les murs.
//
// Payload (valeurs 16 bits) :
//   0  rayon de l'onde (1/256 bloc)   1  portee (1/256 bloc)   2  intensite (0..65535)
//   3  nombre de cibles (64 max)
//   4+ par cible : dx, dy, dz depuis les yeux (signe, 1/64 bloc), type
// Types : 0 joueur, 1 hostile, 2 passif, 3 diamant/emeraude, 4 or/debris, 5 fer, 6 cuivre,
//         7 redstone, 8 lapis, 9 charbon (couleurs dans mcdata_sonar.fsh).
public final class SonarPoc implements Poc, PocCommands {

    public static final String EFFECT = "minecraft:mcdata_sonar";
    private static final int PULSE_TICKS = 70;
    private static final int MAX_TARGETS = 64;
    private static final int ORE_SCAN_RADIUS = 20;
    private static final int ORE_SCAN_EVERY = 30;
    private static final int MAX_ORES = 128;
    private static final List<String> MODES = List.of("all", "mobs", "ores");

    private final McData plugin;
    private final Map<UUID, PlayerState> states = new ConcurrentHashMap<>();

    public SonarPoc(McData plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "sonar";
    }

    @Override
    public String postEffect() {
        return EFFECT;
    }

    @Override
    public String description() {
        return Lang.t("Onde sonar 3D sur le décor et marqueurs de joueurs, mobs et minerais à travers les murs.", "3D sonar wave over the scenery, with player, mob and ore markers through walls.");
    }

    @Override
    public void start(Player player) {
        if (states.containsKey(player.getUniqueId())) {
            return;
        }
        plugin.getPocRegistry().stopAll(player);
        PlayerState st = new PlayerState();
        states.put(player.getUniqueId(), st);
        plugin.getChannel().addFeed(player, name(), counter -> encodePayload(player, st));
        plugin.getPostEffects().apply(player, EFFECT);
        player.sendMessage(Lang.t("[MCDATA] Sonar activé (portée " + st.range + " blocs, mode " + st.mode
                + "). Commandes : /mcdata sonar ping, mode <all|mobs|ores>, range <16..64>.", "[MCDATA] Sonar on (range " + st.range + " blocks, mode " + st.mode
                + "). Commands: /mcdata sonar ping, mode <all|mobs|ores>, range <16..64>."));
    }

    @Override
    public void stop(Player player) {
        if (states.remove(player.getUniqueId()) == null) {
            return;
        }
        plugin.getChannel().removeFeed(player, name());
        plugin.getPostEffects().clear(player);
        player.sendMessage(Lang.t("[MCDATA] Sonar arrêté.", "[MCDATA] Sonar stopped."));
    }

    @Override
    public boolean isRunning(Player player) {
        return states.containsKey(player.getUniqueId());
    }

    @Override
    public boolean onSubCommand(Player player, String label, String[] args) {
        switch (args[1].toLowerCase()) {
            case "ping" -> triggerPing(player);
            case "mode" -> {
                if (args.length < 3) {
                    player.sendMessage(Lang.t("[MCDATA] Usage : /" + label + " sonar mode <all|mobs|ores>", "[MCDATA] Usage: /" + label + " sonar mode <all|mobs|ores>"));
                } else {
                    setMode(player, args[2]);
                }
            }
            case "range" -> {
                if (args.length < 3) {
                    player.sendMessage(Lang.t("[MCDATA] Usage : /" + label + " sonar range <16..64>", "[MCDATA] Usage: /" + label + " sonar range <16..64>"));
                } else {
                    try {
                        setRange(player, Integer.parseInt(args[2]));
                    } catch (NumberFormatException e) {
                        player.sendMessage(Lang.t("[MCDATA] Portée invalide : " + args[2], "[MCDATA] Invalid range: " + args[2]));
                    }
                }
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
            return List.of("on", "off", "ping", "mode", "range");
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("mode")) {
            return MODES;
        }
        if (args.length == 3 && args[1].equalsIgnoreCase("range")) {
            return List.of("16", "32", "48", "64");
        }
        return List.of();
    }

    private PlayerState ensure(Player player) {
        if (!isRunning(player)) {
            start(player);
        }
        return states.get(player.getUniqueId());
    }

    // Relance l'onde depuis le joueur et force un nouveau scan des minerais.
    public void triggerPing(Player player) {
        PlayerState st = ensure(player);
        if (st != null) {
            st.pulseTick = 0;
            st.oreScanCooldown = 0;
        }
    }

    public void setMode(Player player, String mode) {
        String m = mode.toLowerCase();
        if (!MODES.contains(m)) {
            player.sendMessage(Lang.t("[MCDATA] Mode invalide : " + mode + " (all, mobs, ores).", "[MCDATA] Invalid mode: " + mode + " (all, mobs, ores)."));
            return;
        }
        PlayerState st = ensure(player);
        if (st == null) {
            return;
        }
        st.mode = m;
        st.oreScanCooldown = 0;
        player.sendMessage(Lang.t("[MCDATA] Sonar : mode " + m + ".", "[MCDATA] Sonar: mode " + m + "."));
    }

    public void setRange(Player player, int range) {
        PlayerState st = ensure(player);
        if (st == null) {
            return;
        }
        st.range = Math.max(16, Math.min(64, range));
        st.oreScanCooldown = 0;
        player.sendMessage(Lang.t("[MCDATA] Sonar : portée " + st.range + " blocs.", "[MCDATA] Sonar: range " + st.range + " blocks."));
    }

    private int[] encodePayload(Player player, PlayerState st) {
        Location eye = player.getEyeLocation();
        double maxRange = st.range;
        double maxSq = maxRange * maxRange;
        // Onde : expansion sur 78 % du cycle, puis fondu.
        float progress = (float) st.pulseTick / PULSE_TICKS;
        st.pulseTick = (st.pulseTick + 1) % PULSE_TICKS;
        float radiusNorm = Math.min(1f, progress / 0.78f);
        double pulseRadius = radiusNorm * maxRange;
        float intensity = progress < 0.78f
                ? 1f - 0.35f * radiusNorm
                : Math.max(0f, 0.65f * (1f - (progress - 0.78f) / 0.22f));

        List<Target> targets = new ArrayList<>();
        if (st.mode.equals("all") || st.mode.equals("mobs")) {
            for (Entity e : player.getNearbyEntities(maxRange, maxRange * 0.75, maxRange)) {
                int type;
                if (e instanceof Player) {
                    type = 0;
                } else if (e instanceof Monster) {
                    type = 1;
                } else if (e instanceof Animals) {
                    type = 2;
                } else {
                    continue;
                }
                Location loc = e.getLocation();
                double x = loc.getX(), y = loc.getY() + e.getHeight() * 0.5, z = loc.getZ();
                double d2 = distSq(x, y, z, eye);
                if (d2 <= maxSq) {
                    targets.add(new Target(x, y, z, type, d2));
                }
            }
        }
        if (st.mode.equals("all") || st.mode.equals("ores")) {
            if (st.oreScanCooldown <= 0) {
                st.cachedOres = scanOres(eye, Math.min(st.range, ORE_SCAN_RADIUS));
                st.oreScanCooldown = ORE_SCAN_EVERY;
            } else {
                st.oreScanCooldown--;
            }
            for (Target ore : st.cachedOres) {
                double d2 = distSq(ore.x(), ore.y(), ore.z(), eye);
                if (d2 <= maxSq) {
                    targets.add(new Target(ore.x(), ore.y(), ore.z(), ore.type(), d2));
                }
            }
        }

        targets.sort(Comparator.comparingDouble(Target::distSq));
        int count = Math.min(targets.size(), MAX_TARGETS);
        int[] out = new int[4 + count * 4];
        out[0] = clampU16((int) Math.round(pulseRadius * 256.0));
        out[1] = clampU16((int) Math.round(maxRange * 256.0));
        out[2] = clampU16(Math.round(intensity * 65535f));
        out[3] = count;
        for (int i = 0; i < count; i++) {
            Target t = targets.get(i);
            int base = 4 + i * 4;
            out[base] = toI16Fixed64(t.x() - eye.getX());
            out[base + 1] = toI16Fixed64(t.y() - eye.getY());
            out[base + 2] = toI16Fixed64(t.z() - eye.getZ());
            out[base + 3] = t.type() & 0xF;
        }
        return out;
    }

    private static double distSq(double x, double y, double z, Location eye) {
        double dx = x - eye.getX(), dy = y - eye.getY(), dz = z - eye.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    // Minerais dans un pave (rayon horizontal radius, vertical radius/2) ; garde les MAX_ORES plus
    // proches pour que le charbon lointain ne pousse pas dehors les minerais rares.
    private static List<Target> scanOres(Location center, int radius) {
        World w = center.getWorld();
        if (w == null) {
            return List.of();
        }
        int cx = center.getBlockX(), cy = center.getBlockY(), cz = center.getBlockZ();
        int minY = Math.max(w.getMinHeight(), cy - radius / 2);
        int maxY = Math.min(w.getMaxHeight() - 1, cy + radius / 2);
        List<Target> found = new ArrayList<>();
        for (int y = minY; y <= maxY; y++) {
            for (int z = cz - radius; z <= cz + radius; z++) {
                for (int x = cx - radius; x <= cx + radius; x++) {
                    int type = classifyOre(w.getBlockAt(x, y, z).getType());
                    if (type < 0) {
                        continue;
                    }
                    double px = x + 0.5, py = y + 0.5, pz = z + 0.5;
                    found.add(new Target(px, py, pz, type, distSq(px, py, pz, center)));
                }
            }
        }
        if (found.size() > MAX_ORES) {
            found.sort(Comparator.comparingDouble(Target::distSq));
            return List.copyOf(found.subList(0, MAX_ORES));
        }
        return found;
    }

    private static int classifyOre(Material m) {
        return switch (m) {
            case DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE, EMERALD_ORE, DEEPSLATE_EMERALD_ORE -> 3;
            case GOLD_ORE, DEEPSLATE_GOLD_ORE, NETHER_GOLD_ORE, ANCIENT_DEBRIS -> 4;
            case IRON_ORE, DEEPSLATE_IRON_ORE -> 5;
            case COPPER_ORE, DEEPSLATE_COPPER_ORE -> 6;
            case REDSTONE_ORE, DEEPSLATE_REDSTONE_ORE -> 7;
            case LAPIS_ORE, DEEPSLATE_LAPIS_ORE -> 8;
            case COAL_ORE, DEEPSLATE_COAL_ORE -> 9;
            default -> -1;
        };
    }

    private static int clampU16(int v) {
        return Math.max(0, Math.min(65535, v));
    }

    private static int toI16Fixed64(double v) {
        int q = (int) Math.round(v * 64.0);
        return Math.max(-32768, Math.min(32767, q)) & 0xFFFF;
    }

    private static final class PlayerState {
        String mode = "all";
        int range = 32;
        int pulseTick = 0;
        List<Target> cachedOres = List.of();
        int oreScanCooldown = 0;
    }

    private record Target(double x, double y, double z, int type, double distSq) {}
}
