package ovh.futiax.mcdata;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import ovh.futiax.mcdata.channel.BeaconChannel;
import ovh.futiax.mcdata.command.McDataCommand;
import ovh.futiax.mcdata.poc.PocRegistry;
import ovh.futiax.mcdata.poc.HoloPoc;
import ovh.futiax.mcdata.poc.ProbePoc;
import ovh.futiax.mcdata.poc.SonarPoc;
import ovh.futiax.mcdata.poc.VideoPoc;
import ovh.futiax.mcdata.poc.WhiteboardPoc;
import ovh.futiax.mcdata.poc.Poc;

import ovh.futiax.doommc.DoomMc;

import java.util.List;

// MCDATA : canal universel serveur -> client par map packets + post effects.
//
// Le plugin fournit l'infrastructure commune (balise, post-effects, resource pack) et enregistre
// des POCs qui s'y branchent. Chaque POC est un module autonome : il enregistre son feed de
// donnees dans le BeaconChannel et pousse son post-effect aux joueurs qui l'utilisent.
//
// Le resource pack (pack/) contient les shaders core modifies (text.vsh/fsh reconnaissent la
// balise et la deplacent en coin bas-gauche) et un post-effect par POC.
//
// Il heberge aussi DOOMMC (ovh.futiax.doommc : /doom, /doomprobe). La video (/video, /stream,
// /photo, /vmc et le son) est le plugin VMC, a part (repo Futiax/VMC) : s'il est installe,
// /mcdata video (son mcmm et ses post effects) et /mcdata pcm (son moteur de son) existent ; sinon
// non. VmcLink est le seul point de contact avec ses classes.
// Chaque plugin pousse son propre resource pack ; les deux ont le MEME core/text.vsh et text.fsh.
public final class McData extends JavaPlugin {

    private ResourcePackService resourcePack;
    private PostEffects postEffects;
    private BeaconChannel channel;
    private PocRegistry pocRegistry;
    private ExplainGraph explainGraph;
    private Poc pcm;                    // null sans VMC
    private DoomMc doom;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Lang.load(getConfig());

        resourcePack = new ResourcePackService(this);
        resourcePack.enable();

        // Les post-effects connus : ceux des POCs enregistres (plus tard, apres le registry).
        postEffects = new PostEffects(this, List.of());

        int rate = getConfig().getInt("channel-rate", 20);
        channel = new BeaconChannel(this, rate);

        pocRegistry = new PocRegistry();
        pocRegistry.register(new ProbePoc(this));
        pocRegistry.register(new HoloPoc(this));
        pocRegistry.register(new SonarPoc(this));
        pocRegistry.register(new WhiteboardPoc(this));
        // video et pcm reposent sur VMC : son mcmm, ses post effects (custom_palette, vmc_data*)
        // et ses grains de son sont dans SON resource pack.
        if (VmcLink.present(getServer())) {
            pocRegistry.register(new VideoPoc(this));
            pcm = VmcLink.pcmPoc(this);
            pocRegistry.register(pcm);
        } else {
            getLogger().info(Lang.t("VMC absent : /mcdata video et /mcdata pcm indisponibles.",
                    "VMC not installed: /mcdata video and /mcdata pcm unavailable."));
        }
        explainGraph = new ExplainGraph(this);

        // Maintenant que les POCs sont connus, on reconstruit PostEffects avec leurs effets.
        java.util.ArrayList<String> known = new java.util.ArrayList<>();
        for (ovh.futiax.mcdata.poc.Poc poc : pocRegistry.all()) {
            if (!poc.postEffect().isEmpty()) {
                known.add(poc.postEffect());
            }
        }
        postEffects = new PostEffects(this, known);

        PluginCommand cmd = getCommand("mcdata");
        if (cmd != null) {
            McDataCommand handler = new McDataCommand(this);
            cmd.setExecutor(handler);
            cmd.setTabCompleter(handler);
        }

        // En premier : le pack doit partir avant les /posteffect des modules (ordre des listeners)
        getServer().getPluginManager().registerEvents(new JoinListener(this), this);

        doom = new DoomMc(this);
        doom.onEnable();

        getLogger().info(Lang.t("MCDATA activé : ", "MCDATA enabled: ") + pocRegistry.all().size() + Lang.t(" POC enregistré(s) : ", " POC(s) registered: ")
                + pocRegistry.all().stream().map(p -> p.name()).toList());
    }

    @Override
    public void onDisable() {
        if (doom != null) {
            doom.onDisable();
        }
        if (pcm != null) {
            VmcLink.stopPcm(pcm);
        }
        if (explainGraph != null) {
            explainGraph.hideAll();
        }
        if (pocRegistry != null) {
            for (org.bukkit.entity.Player player : getServer().getOnlinePlayers()) {
                pocRegistry.stopAll(player);
            }
        }
        if (channel != null) {
            channel.stopAll();
        }
        if (postEffects != null) {
            postEffects.clearAll();
        }
        if (resourcePack != null) {
            resourcePack.disable();
        }
    }

    public ResourcePackService getResourcePack() {
        return resourcePack;
    }

    public PostEffects getPostEffects() {
        return postEffects;
    }

    public BeaconChannel getChannel() {
        return channel;
    }

    public ExplainGraph getExplainGraph() {
        return explainGraph;
    }

    public PocRegistry getPocRegistry() {
        return pocRegistry;
    }

    // mcmm et sa palette pour /mcdata video : mcmm-path / palette-path de la config s'ils sont
    // renseignes, sinon ceux de VMC (qui embarque mcmm), sinon null.
    public String getMcmmPath() {
        String configured = getConfig().getString("mcmm-path", "");
        if (configured != null && !configured.isBlank() && java.nio.file.Files.isExecutable(java.nio.file.Path.of(configured))) {
            return configured;
        }
        return VmcLink.present(getServer()) ? VmcLink.mcmmPath(getServer()) : null;
    }

    public String getPalettePath() {
        String configured = getConfig().getString("palette-path", "");
        if (configured != null && !configured.isBlank() && java.nio.file.Files.exists(java.nio.file.Path.of(configured))) {
            return configured;
        }
        return VmcLink.present(getServer()) ? VmcLink.palettePath(getServer()) : null;
    }
}
