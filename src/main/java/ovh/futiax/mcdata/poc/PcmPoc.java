package ovh.futiax.mcdata.poc;

import org.bukkit.Bukkit;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import ovh.futiax.mcdata.Lang;
import ovh.futiax.mcdata.McData;
import ovh.futiax.mcdata.VmcLink;
import ovh.futiax.minecraftvideo.MinecraftVideoPlugin;
import ovh.futiax.minecraftvideo.MediaCache;
import ovh.futiax.minecraftvideo.pcm.PcmAnalyzer.Voice;
import ovh.futiax.minecraftvideo.pcm.PcmFeed;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// POC "pcm" : de l'audio quelconque SANS mod client, rien qu'avec des paquets de son vanilla.
//
// Le moteur (PcmAnalyzer, PcmFeed) et les grains du resource pack sont ceux du plugin VMC (son
// des videos sans mod) : ce POC n'est enregistre que si VMC est installe (VmcLink). Ici : une
// trame de voix par tick rejouee depuis le main thread par l'API Bukkit (Player#playSound sur
// l'entite du joueur : le son le suit).
//
// Limites assumees : la phase est perdue a chaque grain (son « robotique », c'est un vocodeur),
// resolution temporelle de 50 ms, pitch limite a 0,5..2 par le client, ~250 sons simultanes au
// plus cote client (ici <= 2 x (voix + 6) en cours).
//
//   /mcdata pcm play <url|fichier> [voix] [all]   (all : tous les joueurs en ligne l'entendent)
//   /mcdata pcm gain <x>                          volume global (defaut 1)
//   /mcdata pcm stop
public final class PcmPoc implements Poc, PocCommands {

    static final int DEFAULT_VOICES = PcmFeed.DEFAULT_VOICES, MAX_VOICES = PcmFeed.MAX_VOICES;
    private static final int PREBUFFER = 4;
    private static final int CAPACITY = 40;    // 2 s de trames d'avance

    private final McData plugin;
    private volatile Session session;
    private volatile double gain = 1.0;

    private final class Session {
        final String source;
        final Set<UUID> listeners = ConcurrentHashMap.newKeySet();
        final int voices;
        volatile boolean stopped;
        volatile PcmFeed feed;          // null tant que la source se telecharge
        boolean started;
        long played, underruns;
        Thread reader;
        BukkitTask task;

        Session(String source, int voices) {
            this.source = source;
            this.voices = voices;
        }
    }

    public PcmPoc(McData plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "pcm";
    }

    @Override
    public String postEffect() {
        return "";
    }

    @Override
    public String description() {
        return Lang.t("Audio quelconque sans mod : FFT côté serveur, grains de sinus et de bruit rejoués en paquets de son.",
                "Arbitrary audio without mods: server-side FFT, sine and noise grains replayed as sound packets.");
    }

    @Override
    public void start(Player player) {
        player.sendMessage(Lang.t("[MCDATA] Utilisation : /mcdata pcm play <url|fichier> [voix 1-48] [all]",
                "[MCDATA] Usage: /mcdata pcm play <url|file> [voices 1-48] [all]"));
    }

    @Override
    public void stop(Player player) {
        Session s = session;
        if (s == null || !s.listeners.remove(player.getUniqueId())) {
            return;
        }
        player.sendMessage(Lang.t("[MCDATA] Son PCM coupé.", "[MCDATA] PCM sound stopped."));
        if (s.listeners.isEmpty()) {
            end(s, null);
        }
    }

    @Override
    public boolean isRunning(Player player) {
        Session s = session;
        return s != null && s.listeners.contains(player.getUniqueId());
    }

    public void stopAll() {
        Session s = session;
        if (s != null) {
            end(s, null);
        }
    }

    // ---------------------------------------------------------------- commandes

    @Override
    public boolean onSubCommand(Player player, String label, String[] args) {
        String sub = args[1].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "play" -> {
                if (args.length < 3) {
                    start(player);
                    return true;
                }
                int voices = DEFAULT_VOICES;
                boolean all = false;
                for (int i = 3; i < args.length; i++) {
                    if (args[i].equalsIgnoreCase("all")) {
                        all = true;
                    } else {
                        try {
                            voices = Math.max(1, Math.min(MAX_VOICES, Integer.parseInt(args[i])));
                        } catch (NumberFormatException e) {
                            player.sendMessage(Lang.t("[MCDATA] Nombre de voix invalide : ", "[MCDATA] Invalid voice count: ") + args[i]);
                            return true;
                        }
                    }
                }
                play(player, args[2], voices, all ? Bukkit.getOnlinePlayers() : List.of(player));
                return true;
            }
            case "stop" -> {
                Session s = session;
                if (s == null) {
                    player.sendMessage(Lang.t("[MCDATA] Aucun son PCM en cours.", "[MCDATA] No PCM sound playing."));
                } else {
                    end(s, Lang.t("arrêté par ", "stopped by ") + player.getName());
                }
                return true;
            }
            case "gain" -> {
                if (args.length >= 3) {
                    try {
                        gain = Math.max(0.05, Math.min(8, Double.parseDouble(args[2])));
                    } catch (NumberFormatException e) {
                        player.sendMessage(Lang.t("[MCDATA] Gain invalide.", "[MCDATA] Invalid gain."));
                        return true;
                    }
                }
                player.sendMessage(Lang.t("[MCDATA] Gain PCM : ", "[MCDATA] PCM gain: ") + gain);
                return true;
            }
            case "status" -> {
                Session s = session;
                player.sendMessage(s == null ? Lang.t("[MCDATA] Aucun son PCM en cours.", "[MCDATA] No PCM sound playing.")
                        : Lang.t("[MCDATA] PCM : ", "[MCDATA] PCM: ") + s.source + " | " + s.voices
                        + Lang.t(" voix | ", " voices | ") + s.listeners.size() + Lang.t(" auditeur(s) | ", " listener(s) | ")
                        + s.played + Lang.t(" ticks joués, ", " ticks played, ") + s.underruns
                        + Lang.t(" trous | tampon ", " gaps | buffer ") + (s.feed != null ? s.feed.buffered() : 0));
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    @Override
    public List<String> tabComplete(String[] args) {
        if (args.length == 2) {
            return List.of("play", "stop", "gain", "status");
        }
        if (args.length == 4 && args[1].equalsIgnoreCase("play")) {
            return List.of("12", "24", "32", "48", "all");
        }
        if (args.length == 5 && args[1].equalsIgnoreCase("play")) {
            return List.of("all");
        }
        return List.of();
    }

    // ---------------------------------------------------------------- lecture

    private void play(Player issuer, String source, int voices, Collection<? extends Player> listeners) {
        Session old = session;
        if (old != null) {
            end(old, null);
        }
        Session s = new Session(stripQuotes(source), voices);
        listeners.forEach(p -> s.listeners.add(p.getUniqueId()));
        session = s;
        issuer.sendMessage(Lang.t("[MCDATA] PCM : préparation de ", "[MCDATA] PCM: preparing ") + s.source + " ("
                + voices + Lang.t(" voix, ", " voices, ") + s.listeners.size() + Lang.t(" auditeur(s))...", " listener(s))..."));
        s.reader = new Thread(() -> prepare(s), "MCDATA-pcm");
        s.reader.setDaemon(true);
        s.reader.start();
        s.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(s), 1L, 1L);
    }

    private void tick(Session s) {
        if (s.stopped) {
            return;
        }
        PcmFeed feed = s.feed;
        if (feed == null) {
            return;                     // telechargement en cours
        }
        if (!s.started) {
            if (feed.buffered() < PREBUFFER && !feed.isFinished()) {
                return;
            }
            s.started = true;
        }
        List<Voice> frame = feed.poll();
        if (frame == null) {
            if (feed.isDrained()) {
                String err = feed.error();
                end(s, err != null ? Lang.t("erreur : ", "error: ") + err : Lang.t("fin du son", "end of sound"));
            } else {
                s.underruns++;
            }
            return;
        }
        s.played++;
        for (UUID id : s.listeners) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) {
                continue;
            }
            for (Voice v : frame) {
                p.playSound(p, v.sound(), SoundCategory.RECORDS, v.volume(), v.pitch());
            }
        }
    }

    // Thread de preparation : telechargement eventuel (cache de VMC), puis decodage par PcmFeed.
    // Il attend la fin du decodage pour rendre la reference du cache.
    private void prepare(Session s) {
        MinecraftVideoPlugin vmc = VmcLink.present(plugin.getServer()) ? VmcLink.get(plugin.getServer()) : null;
        MediaCache cache = vmc != null ? vmc.getMediaCache() : null;
        String ffmpegPath = vmc != null ? vmc.getTools().ffmpeg() : "ffmpeg";
        boolean referenced = false;
        try {
            String path = s.source;
            if (cache != null && cache.isCacheable(s.source)) {
                cache.reference(s.source);
                referenced = true;
                path = cache.acquire(s.source, () -> s.stopped);
            }
            if (s.stopped) {
                return;
            }
            PcmFeed feed = new PcmFeed(ffmpegPath, path, 0, s.voices, () -> gain, CAPACITY);
            s.feed = feed;
            if (s.stopped) {            // end() est passe entre-temps sans voir le flux
                feed.close();
            }
            feed.join();
        } catch (IOException e) {
            if (!s.stopped) {
                String msg = e.getMessage();
                Bukkit.getScheduler().runTask(plugin, () -> end(s, Lang.t("erreur : ", "error: ") + msg));
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            if (referenced) {
                cache.release(s.source);
            }
        }
    }

    private void end(Session s, String reason) {
        if (s.stopped) {
            return;
        }
        s.stopped = true;
        if (session == s) {
            session = null;
        }
        if (s.task != null) {
            s.task.cancel();
        }
        PcmFeed feed = s.feed;
        if (feed != null) {
            feed.close();
        }
        if (s.reader != null) {
            s.reader.interrupt();
        }
        if (reason != null) {
            Runnable notify = () -> {
                for (UUID id : s.listeners) {
                    Player pl = Bukkit.getPlayer(id);
                    if (pl != null) {
                        pl.sendMessage(Lang.t("[MCDATA] PCM terminé (", "[MCDATA] PCM finished (") + reason + ").");
                    }
                }
            };
            if (Bukkit.isPrimaryThread()) {
                notify.run();
            } else {
                Bukkit.getScheduler().runTask(plugin, notify);
            }
        }
    }

    private static String stripQuotes(String s) {
        if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
}
