package ovh.futiax.mcdata;

import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import ovh.futiax.mcdata.poc.PcmPoc;
import ovh.futiax.mcdata.poc.Poc;
import ovh.futiax.minecraftvideo.MinecraftVideoPlugin;

// Le seul endroit de MCDATA qui touche aux classes de VMC (plugin a part, softdepend dans
// plugin.yml, donc active avant nous s'il est la). Rien ici n'est appele sans present() : sans
// VMC, ses classes ne sont jamais chargees et MCDATA tourne sans /mcdata pcm.
public final class VmcLink {

    static final String PLUGIN = "VMC";

    private VmcLink() {
    }

    public static boolean present(Server server) {
        Plugin p = server.getPluginManager().getPlugin(PLUGIN);
        return p != null && p.isEnabled();
    }

    public static MinecraftVideoPlugin get(Server server) {
        return (MinecraftVideoPlugin) server.getPluginManager().getPlugin(PLUGIN);
    }

    static String mcmmPath(Server server) {
        return get(server).resolveMcmmPath();
    }

    static String palettePath(Server server) {
        return get(server).resolvePalettePath();
    }

    static Poc pcmPoc(McData plugin) {
        return new PcmPoc(plugin);
    }

    static void stopPcm(Poc pcm) {
        ((PcmPoc) pcm).stopAll();
    }
}
