package ovh.futiax.mcdata.poc;

import org.bukkit.entity.Player;

import java.util.List;

// Sous-commandes propres a un POC : /mcdata <poc> <sous-commande> [args...]. McDataCommand garde
// on|off|toggle et la cible ; tout autre mot en args[1] est passe ici.
public interface PocCommands {

    // args = arguments complets de /mcdata (args[0] = nom du POC, args[1] = sous-commande).
    // Renvoie false si la sous-commande est inconnue (McDataCommand retombe alors sur le toggle).
    boolean onSubCommand(Player player, String label, String[] args);

    // Completion : args.length == 2 -> sous-commandes ; au-dela, leurs arguments.
    List<String> tabComplete(String[] args);
}
