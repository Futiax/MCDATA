package ovh.futiax.doommc;

import ovh.futiax.mcdata.Lang;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// /doom                         bascule une partie solo pour soi
// /doom [on|off] [joueur]       solo pour un joueur, ou le sort de sa partie
// /doom coop|arena [joueurs...] nouvelle partie a plusieurs (soi d'abord si on est un joueur, 4 au plus)
// /doom join <hote> [joueur]    rejoint la partie de l'hote (coop ou arene)
// /doom leave [joueur]          quitte la partie
final class DoomCommand implements TabExecutor {

    // Methode et pas constante : la langue peut changer a chaud (/mcdata lang).
    private static String controls() {
        return Lang.t("Bouger : touches de déplacement, sprint = courir. Tirer : saut ou clic gauche.", "Move: movement keys, sprint = run. Fire: jump or left-click.")
            + Lang.t(" Utiliser (portes, interrupteurs) : s'accroupir ou clic droit. Armes : cases 1 à 7 de la barre. /doom leave pour quitter.", " Use (doors, switches): sneak or right-click. Weapons: hotbar slots 1 to 7. /doom leave to quit.")
            // Le serveur ne voit pas ce reglage client : en OIT, text.fsh jette la balise -> doom_view rouge
            + Lang.t(" Écran rouge ? Désactive la transparence améliorée (options vidéo, ou F3+X).", " Red screen? Turn off improved transparency (video options, or F3+X).");
    }
    private static final List<String> WORDS = List.of("on", "off", "coop", "arena", "join", "leave");

    private final DoomMc plugin;

    DoomCommand(DoomMc plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        DoomGames games = plugin.getGames();
        Player self = sender instanceof Player p ? p : null;
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        List<Player> named = new ArrayList<>();
        for (int i = WORDS.contains(sub) ? 1 : 0; i < args.length; i++) {
            Player p = plugin.getServer().getPlayerExact(args[i]);
            if (p == null) {
                sender.sendMessage(Lang.t("[DOOMMC] Aucun joueur en ligne nommé ", "[DOOMMC] No online player named ") + args[i] + ".");
                return true;
            }
            if (!named.contains(p)) {
                named.add(p);
            }
        }
        switch (sub) {
            case "coop", "arena" -> {
                List<Player> players = new ArrayList<>();
                if (self != null) {
                    players.add(self);
                }
                for (Player p : named) {
                    if (!players.contains(p)) {
                        players.add(p);
                    }
                }
                if (players.isEmpty()) {
                    return usage(sender, label);
                }
                if (players.size() > EngineProcess.SLOTS) {
                    sender.sendMessage(Lang.t("[DOOMMC] 4 joueurs au maximum.", "[DOOMMC] 4 players at most."));
                    return true;
                }
                DoomGames.Mode mode = sub.equals("coop") ? DoomGames.Mode.COOP : DoomGames.Mode.ARENA;
                if (start(sender, mode, players)) {
                    String host = players.get(0).getName();
                    for (Player p : players) {
                        p.sendMessage("[DOOMMC] " + (mode == DoomGames.Mode.COOP ? "Partie coop" : Lang.t("Partie arène (deathmatch, sans monstres)", "Arena game (deathmatch, no monsters)"))
                                + Lang.t(" lancée. Les autres peuvent rejoindre avec /doom join ", " started. Others can join with /doom join ") + host + ". " + controls());
                    }
                }
            }
            case "join" -> {
                Player host = named.isEmpty() ? null : named.get(0);
                Player player = named.size() > 1 ? named.get(1) : self;
                if (host == null || player == null) {
                    return usage(sender, label);
                }
                String error = games.join(host, player);
                if (error != null) {
                    sender.sendMessage("[DOOMMC] " + error);
                } else {
                    player.sendMessage(Lang.t("[DOOMMC] Tu as rejoint la partie de ", "[DOOMMC] You joined the game of ") + host.getName() + ". " + controls());
                }
            }
            case "leave", "off" -> {
                Player player = named.isEmpty() ? self : named.get(0);
                if (player == null) {
                    return usage(sender, label);
                }
                games.leave(player);
                player.sendMessage(Lang.t("[DOOMMC] Doom arrêté.", "[DOOMMC] Doom stopped."));
            }
            default -> {    // "", "on" ou un nom : solo
                Player player = named.isEmpty() ? self : named.get(0);
                if (player == null) {
                    return usage(sender, label);
                }
                if (!sub.equals("on") && games.isPlaying(player)) {
                    games.leave(player);
                    player.sendMessage(Lang.t("[DOOMMC] Doom arrêté.", "[DOOMMC] Doom stopped."));
                } else if (start(sender, DoomGames.Mode.SOLO, List.of(player))) {
                    player.sendMessage(Lang.t("[DOOMMC] Doom lancé (E1M1, solo). ", "[DOOMMC] Doom started (E1M1, solo). ") + controls());
                }
            }
        }
        return true;
    }

    private boolean start(CommandSender sender, DoomGames.Mode mode, List<Player> players) {
        try {
            plugin.getGames().create(mode, players);
            return true;
        } catch (IOException e) {
            plugin.getLogger().warning(Lang.t("Le moteur Doom n'a pas démarré : ", "The Doom engine did not start: ") + e.getMessage());
            sender.sendMessage(Lang.t("[DOOMMC] Le moteur Doom n'a pas pu démarrer (voir le log du serveur).", "[DOOMMC] The Doom engine could not start (see the server log)."));
            return false;
        }
    }

    private static boolean usage(CommandSender sender, String label) {
        sender.sendMessage("[DOOMMC] /" + label + Lang.t(" [on|off] [joueur] | /", " [on|off] [player] | /") + label + Lang.t(" coop|arena [joueurs...]", " coop|arena [players...]")
                + " | /" + label + Lang.t(" join <hôte> [joueur] | /", " join <host> [player] | /") + label + Lang.t(" leave [joueur]", " leave [player]"));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String w : WORDS) {
                if (w.startsWith(prefix)) {
                    out.add(w);
                }
            }
        }
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(p.getName());
            }
        }
        return out;
    }
}
