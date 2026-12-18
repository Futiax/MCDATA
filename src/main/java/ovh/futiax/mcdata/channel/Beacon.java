package ovh.futiax.mcdata.channel;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMapData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

// La balise : canal serveur -> shader sans detection. Quatre cadres invisibles autour du joueur
// portent la meme map. Le text.vsh du pack la reconnait a ses 4 premiers texels et deplace son
// quad dans le coin bas-gauche de l'ecran ; text.fsh y recopie la map pixel pour pixel, plus la
// matrice ModelViewMat (rotation de la camera). Les post effects lisent ces pixels a des positions
// fixes. Six cadres (quatre murs, sol, plafond) : le client ne dessine une entite que si elle est
// dans son champ, et au moins un des six l'est quelle que soit l'orientation de la camera.
// Les cadres sont poses autour du bloc des yeux : BeaconChannel les replace (follow) des que le
// joueur change de bloc, sinon la balise sort du champ et les post effects s'eteignent.
public final class Beacon {

    private static final AtomicInteger IDS = new AtomicInteger(2_100_000_000);
    private static final byte FLAG_INVISIBLE = 0x20;
    // Sol et plafond a deux blocs des yeux : un cadre, meme invisible, a une hitbox que le client vise
    // avant le bloc. Pose sur le dessus du bloc sous les pieds, il empechait de casser ce bloc ; a -2
    // (face "haut", donc au fond du bloc du sol) et +2 il reste a l'interieur des blocs pleins.
    // voisin (dx, dy, dz), direction d'item frame tournee vers le joueur (0 bas, 1 haut, 2 nord,
    // 3 sud, 4 ouest, 5 est), yaw et pitch du paquet de spawn
    private static final int[][] RING = {
            {0, 0, -1, 3, 0, 0}, {0, 0, 1, 2, 180, 0}, {-1, 0, 0, 5, 270, 0}, {1, 0, 0, 4, 90, 0},
            {0, -2, 0, 1, 0, -90}, {0, 2, 0, 0, 0, 90}};

    // anchor = bloc des yeux au moment de la pose (x, y, z) ; mutable pour le follow.
    public record Handle(int mapId, int[] entityIds, int[] anchor) {}

    // Les six cadres autour du bloc des yeux du joueur.
    public static Handle attach(Player player) {
        int mapId = IDS.getAndIncrement();
        int[] entityIds = new int[RING.length];
        Handle h = new Handle(mapId, entityIds, new int[3]);
        spawn(player, h);
        return h;
    }

    // Replace les cadres si le joueur a change de bloc. Renvoie true si la balise a bouge.
    public static boolean follow(Player player, Handle beacon) {
        Location eye = player.getEyeLocation();
        int[] a = beacon.anchor();
        if (a[0] == eye.getBlockX() && a[1] == eye.getBlockY() && a[2] == eye.getBlockZ()) {
            return false;
        }
        detach(player, beacon);
        spawn(player, beacon);
        return true;
    }

    // Nouveaux ids a chaque pose : un cadre (entite accrochee) ne se teleporte pas proprement.
    // Meme mapId : le client garde l'image deja recue, pas de trou d'une image.
    private static void spawn(Player player, Handle h) {
        Location eye = player.getEyeLocation();
        int bx = eye.getBlockX(), by = eye.getBlockY(), bz = eye.getBlockZ();
        h.anchor()[0] = bx;
        h.anchor()[1] = by;
        h.anchor()[2] = bz;
        int[] entityIds = h.entityIds();
        ItemStack map = ItemStack.builder().type(ItemTypes.FILLED_MAP).amount(1)
                .component(ComponentTypes.MAP_ID, h.mapId()).build();
        for (int i = 0; i < RING.length; i++) {
            entityIds[i] = IDS.getAndIncrement();
            int[] r = RING[i];
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, new WrapperPlayServerSpawnEntity(
                    entityIds[i], Optional.of(UUID.randomUUID()), EntityTypes.GLOW_ITEM_FRAME,
                    new Vector3d(bx + r[0] + 0.5, by + r[1] + 0.5, bz + r[2] + 0.5),
                    r[5], r[4], r[4], r[3], Optional.empty()));
            List<EntityData<?>> data = List.of(
                    new EntityData<>(ovh.futiax.mcdata.MetadataIndices.ENTITY_FLAGS, EntityDataTypes.BYTE, FLAG_INVISIBLE),
                    new EntityData<>(ovh.futiax.mcdata.MetadataIndices.ITEM_FRAME_ITEM, EntityDataTypes.ITEMSTACK, map));
            PacketEvents.getAPI().getPlayerManager().sendPacket(player,
                    new WrapperPlayServerEntityMetadata(entityIds[i], data));
        }
    }

    // Envoie une image de la balise (map-data complet 128x128).
    public static void send(Player player, Handle beacon, byte[] pixels) {
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, new WrapperPlayServerMapData(
                beacon.mapId(), (byte) 0, false, true, Collections.emptyList(), 128, 128, 0, 0, pixels));
    }

    public static void detach(Player player, Handle beacon) {
        if (player.isOnline()) {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player,
                    new WrapperPlayServerDestroyEntities(beacon.entityIds()));
        }
    }
}
