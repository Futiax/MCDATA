package ovh.futiax.mcdata.command;

import ovh.futiax.mcdata.Lang;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import ovh.futiax.mcdata.McData;
import ovh.futiax.mcdata.poc.Poc;
import ovh.futiax.mcdata.poc.PocCommands;
import ovh.futiax.mcdata.poc.VideoPoc;

import java.util.ArrayList;
import java.util.List;

// /mcdata : point d'entree unique pour tous les POCs.
//   /mcdata list                                  -> liste les POCs et leur etat
//   /mcdata explain                               -> schema en etoile des commandes (ExplainGraph)
//   /mcdata <poc> on|off [player]                 -> demarre/arrete un POC
//   /mcdata <poc> [player]                        -> bascule (toggle)
//   /mcdata stop [player]                         -> arrete tous les POCs d'un joueur
//   /mcdata video play <url> [normal|data] [wan|lan] [player]  -> video avec args
//   /mcdata video stop [player]                   -> arrete la video
//   /mcdata <poc> <sous-commande> [args]          -> sous-commandes propres (holo, sonar, whiteboard)
public final class McDataCommand implements CommandExecutor, TabCompleter {

    private final McData plugin;

    public McDataCommand(McData plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0) {
            sendUsage(sender, label);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "list" -> {
                sender.sendMessage(Lang.t("[MCDATA] POC disponibles :", "[MCDATA] Available POCs:"));
                for (Poc poc : plugin.getPocRegistry().all()) {
                    String state = "";
                    if (sender instanceof Player p && poc.isRunning(p)) {
                        state = Lang.t(" (actif pour vous)", " (active for you)");
                    }
                    sender.sendMessage("  - " + poc.name() + " : " + poc.description() + state);
                }
                return true;
            }
            case "stop" -> {
                Player target = target(sender, args, 1);
                if (target == null) return true;
                plugin.getPocRegistry().stopAll(target);
                sender.sendMessage(Lang.t("[MCDATA] Tous les POC arrêtés pour " + target.getName() + ".", "[MCDATA] All POCs stopped for " + target.getName() + "."));
                return true;
            }
            case "video" -> {
                return handleVideo(sender, label, args);
            }
            case "lang", "language" -> {
                if (args.length < 2 || !(args[1].equalsIgnoreCase("en") || args[1].equalsIgnoreCase("fr"))) {
                    sender.sendMessage(Lang.t("[MCDATA] Langue : ", "[MCDATA] Language: ") + Lang.code()
                            + Lang.t(". Pour changer : /", ". To change: /") + label + " lang <en|fr>");
                    return true;
                }
                plugin.getConfig().set("language", args[1].toLowerCase());
                plugin.saveConfig();
                Lang.load(plugin.getConfig());
                sender.sendMessage(Lang.t("[MCDATA] Langue réglée sur le français (enregistré dans config.yml).",
                        "[MCDATA] Language set to English (saved in config.yml)."));
                return true;
            }
            case "explain" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Lang.t("[MCDATA] /" + label + " explain s'affiche devant un joueur : lance-le en jeu.", "[MCDATA] /" + label + " explain is shown in front of a player: run it in game."));
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("off")) {
                    plugin.getExplainGraph().hide(player);
                } else {
                    plugin.getExplainGraph().toggle(player);
                }
                return true;
            }
            default -> {
                String pocName = args[0].toLowerCase();
                Poc poc = plugin.getPocRegistry().get(pocName);
                if (poc == null) {
                    sender.sendMessage(Lang.t("[MCDATA] POC inconnu : " + pocName + " (voir /" + label + " list)", "[MCDATA] Unknown POC: " + pocName + " (see /" + label + " list)"));
                    return true;
                }
                // Sous-commande propre au POC (ex. /mcdata holo xray). Un mot inconnu retombe sur
                // le toggle, ou il peut etre un nom de joueur.
                if (poc instanceof PocCommands sub && sender instanceof Player player && args.length >= 2
                        && !args[1].equalsIgnoreCase("on") && !args[1].equalsIgnoreCase("off")
                        && sub.onSubCommand(player, label, args)) {
                    return true;
                }
                Player target = target(sender, args, args.length >= 3 ? 2 : 1);
                if (target == null) return true;

                boolean wanted;
                if (args.length >= 2 && (args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) {
                    wanted = args[1].equalsIgnoreCase("on");
                } else {
                    wanted = !poc.isRunning(target);
                }
                if (wanted) {
                    poc.start(target);
                } else {
                    poc.stop(target);
                }
                return true;
            }
        }
    }

    // /mcdata video play <url> [mode] [wall] [player]
    // /mcdata video stop [player]
    // /mcdata video on|off [player]  (ecran normal)
    private boolean handleVideo(CommandSender sender, String label, String[] args) {
        Poc poc = plugin.getPocRegistry().get("video");
        if (poc == null || !(poc instanceof VideoPoc video)) {
            sender.sendMessage(Lang.t("[MCDATA] /mcdata video demande le plugin VMC.", "[MCDATA] /mcdata video needs the VMC plugin."));
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(Lang.t("[MCDATA] Utilisation de video :", "[MCDATA] Video usage:"));
            sender.sendMessage(Lang.t("  /" + label + " video play <url> [normal|data] [wan|lan] [joueur]", "  /" + label + " video play <url> [normal|data] [wan|lan] [player]"));
            sender.sendMessage(Lang.t("  /" + label + " video stop [joueur]", "  /" + label + " video stop [player]"));
            sender.sendMessage(Lang.t("  /" + label + " video on|off [joueur]", "  /" + label + " video on|off [player]"));
            return true;
        }
        switch (args[1].toLowerCase()) {
            case "play" -> {
                if (args.length < 3) {
                    sender.sendMessage(Lang.t("[MCDATA] Il faut une URL : /" + label + " video play <url> [normal|data] [wan|lan] [joueur]", "[MCDATA] A URL is required: /" + label + " video play <url> [normal|data] [wan|lan] [player]"));
                    return true;
                }
                String url = args[2];
                String mode = args.length >= 4 ? args[3] : "normal";
                String wall = args.length >= 5 ? args[4] : "wan";
                Player target = target(sender, args, args.length >= 6 ? 5 : -1);
                if (target == null) return true;
                video.play(target, url, mode, wall);
                return true;
            }
            case "stop" -> {
                Player target = target(sender, args, 2);
                if (target == null) return true;
                video.stop(target);
                return true;
            }
            default -> {
                // on|off ou toggle
                Player target = target(sender, args, args.length >= 3 ? 2 : 1);
                if (target == null) return true;
                boolean wanted = args.length >= 2 && args[1].equalsIgnoreCase("off") ? false
                        : args.length >= 2 && args[1].equalsIgnoreCase("on") ? true
                        : !video.isRunning(target);
                if (wanted) video.start(target); else video.stop(target);
                return true;
            }
        }
    }

    private Player target(CommandSender sender, String[] args, int index) {
        if (index >= 0 && args.length > index) {
            Player p = plugin.getServer().getPlayerExact(args[index]);
            if (p == null) {
                sender.sendMessage(Lang.t("[MCDATA] Joueur introuvable : " + args[index], "[MCDATA] Player not found: " + args[index]));
                return null;
            }
            return p;
        }
        if (sender instanceof Player p) {
            return p;
        }
        sender.sendMessage(Lang.t("[MCDATA] La console doit nommer un joueur.", "[MCDATA] The console must name a player."));
        return null;
    }

    private void sendUsage(CommandSender sender, String label) {
        sender.sendMessage(Lang.t("[MCDATA] Utilisation :", "[MCDATA] Usage:"));
        sender.sendMessage("  /" + label + " list");
        sender.sendMessage(Lang.t("  /" + label + " explain : schéma en étoile de toutes les commandes", "  /" + label + " explain: star diagram of every command"));
        sender.sendMessage("  /" + label + " lang <en|fr>" + Lang.t(" : langue des messages", ": message language"));
        sender.sendMessage(Lang.t("  /" + label + " <poc> [on|off] [joueur]", "  /" + label + " <poc> [on|off] [player]"));
        sender.sendMessage(Lang.t("  /" + label + " video play <url> [normal|data] [wan|lan] [joueur]", "  /" + label + " video play <url> [normal|data] [wan|lan] [player]"));
        sender.sendMessage(Lang.t("  /" + label + " video stop [joueur]", "  /" + label + " video stop [player]"));
        sender.sendMessage(Lang.t("  /" + label + " holo|sonar|whiteboard|pcm <sous-commande> (Tab pour la liste)", "  /" + label + " holo|sonar|whiteboard|pcm <subcommand> (Tab for the list)"));
        sender.sendMessage(Lang.t("  /" + label + " stop [joueur]", "  /" + label + " stop [player]"));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.add("list");
            out.add("stop");
            out.add("explain");
            out.add("lang");
            for (Poc poc : plugin.getPocRegistry().all()) out.add(poc.name());
        } else if (args.length == 2 && args[0].equalsIgnoreCase("lang")) {
            out.add("en");
            out.add("fr");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("video")) {
            out.add("play");
            out.add("stop");
            out.add("on");
            out.add("off");
        } else if (args.length == 3 && args[0].equalsIgnoreCase("video") && args[1].equalsIgnoreCase("play")) {
            out.add("<url>");
        } else if (args.length == 4 && args[0].equalsIgnoreCase("video") && args[1].equalsIgnoreCase("play")) {
            out.add("normal");
            out.add("data");
        } else if (args.length == 5 && args[0].equalsIgnoreCase("video") && args[1].equalsIgnoreCase("play")) {
            out.add("wan");
            out.add("lan");
        } else if (args.length >= 2 && plugin.getPocRegistry().get(args[0].toLowerCase()) instanceof PocCommands sub) {
            out.addAll(sub.tabComplete(args));
            if (args.length == 2) {
                for (Player p : plugin.getServer().getOnlinePlayers()) out.add(p.getName());
            }
        } else if (args.length >= 2 && !args[0].equalsIgnoreCase("list") && !args[0].equalsIgnoreCase("stop")
                && !args[0].equalsIgnoreCase("explain") && !args[0].equalsIgnoreCase("lang") && !args[0].equalsIgnoreCase("video")) {
            if (args.length == 2) {
                out.add("on");
                out.add("off");
            }
            for (Player p : plugin.getServer().getOnlinePlayers()) out.add(p.getName());
        }
        String prefix = args[args.length - 1].toLowerCase();
        out.removeIf(s -> !s.toLowerCase().startsWith(prefix));
        return out;
    }
}
