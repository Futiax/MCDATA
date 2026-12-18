package ovh.futiax.mcdata;

import org.bukkit.Material;

import java.util.List;

// Contenu de /mcdata explain : l'etoile (une branche par commande) et, pour chaque branche, le
// graphe detaille de ses flux de donnees. Les noeuds sont places sur une grille (colonne, ligne)
// et colores selon OU le travail se fait : joueur, serveur (Java), natif (C), outil externe, client.
final class ExplainFlows {

    private ExplainFlows() {
    }

    static final char PLAYER = 'P', SERVER = 'S', NATIVE = 'N', EXTERNAL = 'X', CLIENT = 'C';

    static int sideColor(char side) {
        return switch (side) {
            case PLAYER -> 0xFFFFFF;
            case SERVER -> 0xFFD54A;
            case NATIVE -> 0xFF7A7A;
            case EXTERNAL -> 0xC9A0FF;
            default -> 0x6EE7FF; // CLIENT
        };
    }

    // Chaque texte existe en francais et en anglais ; les accesseurs suivent la langue courante.
    record Node(String id, int col, int row, char side, String titleFr, String subFr, String titleEn, String subEn) {
        String title() {
            return Lang.t(titleFr, titleEn);
        }

        String sub() {
            return Lang.t(subFr, subEn);
        }
    }

    record Edge(String from, String to, String labelFr, String labelEn) {
        String label() {
            return Lang.t(labelFr, labelEn);
        }
    }

    record Flow(String summaryFr, String summaryEn, int cols, int rows, List<Node> nodes, List<Edge> edges) {
        String summary() {
            return Lang.t(summaryFr, summaryEn);
        }
    }

    record Branch(String command, int rgb, Material bar, String textFr, String textEn, Flow flow) {
        String text() {
            return Lang.t(textFr, textEn);
        }
    }

    static Node n(String id, int col, int row, char side, String titleFr, String subFr, String titleEn, String subEn) {
        return new Node(id, col, row, side, titleFr, subFr, titleEn, subEn);
    }

    static Edge e(String from, String to, String labelFr, String labelEn) {
        return new Edge(from, to, labelFr, labelEn);
    }

    // Clic sur le centre : vue d'ensemble du canal de donnees (la video, /video et mcmm, est le
    // plugin VMC, qui a son propre /vmc explain).
    static final Flow OVERVIEW = new Flow(
            "Le canal MCDATA : une balise porte les données de chaque tick jusqu'aux shaders du client.",
            "The MCDATA channel: a beacon carries each tick's data up to the client's shaders.",
            5, 1,
            List.of(
                    n("plugin", 0, 0, SERVER, "Plugin MCDATA", "Paper, Java : commandes et ticks",
                                            "Plugin MCDATA", "Paper, Java: commands and ticks"),
                    n("beacon", 1, 0, SERVER, "Balise", "6 cadres invisibles, carte 128×128 de données",
                                            "Beacon", "6 invisible frames, 128×128 data map"),
                    n("text", 2, 0, CLIENT, "text.vsh / text.fsh", "balise → coin bas-gauche + matrices",
                                            "text.vsh / text.fsh", "beacon → bottom-left corner + matrices"),
                    n("decode", 3, 0, CLIENT, "mcdata_decode", "état 64×64 de valeurs 16 bits",
                                            "mcdata_decode", "64×64 state of 16-bit values"),
                    n("posts", 4, 0, CLIENT, "Post effects", "sonar, holo, tableau, probe, doom",
                                            "Post effects", "sonar, holo, whiteboard, probe, doom")),
            List.of(
                    e("plugin", "beacon", "payload u16 à chaque tick", "u16 payload every tick"),
                    e("beacon", "text", "paquet map_data", "map_data packet"),
                    e("text", "decode", "pixels", "pixels"),
                    e("decode", "posts", "StateSampler", "StateSampler")));

    static final List<Branch> BRANCHES = List.of(
            new Branch("/doom", 0xB04CFF, Material.PURPLE_CONCRETE,
                    "Le vrai moteur Doom (doomgeneric, en C) tourne en processus à part ; son état "
                            + "passe par les cartes et les shaders du pack dessinent le jeu.",
                    "The real Doom engine (doomgeneric, in C) runs as a separate process; its state goes through the maps and the pack shaders draw the game.",
                    new Flow("Le moteur calcule, la balise transporte, les shaders dessinent.",
                            "The engine computes, the beacon carries, the shaders draw.", 5, 2,
                            List.of(
                                    n("cmd", 0, 0, PLAYER, "/doom [coop|arena]", "1 à 4 joueurs",
                                            "/doom [coop|arena]", "1 to 4 players"),
                                    n("input", 0, 1, PLAYER, "Entrées", "ZQSD, clics, regard, molette",
                                            "Inputs", "WASD, clicks, look, wheel"),
                                    n("engine", 1, 0, NATIVE, "doommc-engine", "doomgeneric, 1 processus par partie",
                                            "doommc-engine", "doomgeneric, 1 process per game"),
                                    n("frame", 2, 0, SERVER, "Trame par joueur", "valeurs 16 bits (stdout)",
                                            "Frame per player", "16-bit values (stdout)"),
                                    n("beacon", 3, 0, SERVER, "Balise", "carte 128×128 de données",
                                            "Beacon", "128×128 data map"),
                                    n("text", 4, 0, CLIENT, "text.vsh / text.fsh", "balise → coin + matrices",
                                            "text.vsh / text.fsh", "beacon → corner + matrices"),
                                    n("post", 4, 1, CLIENT, "Post effect Doom", "dessine le jeu à l'écran",
                                            "Post effect Doom", "draws the game on screen")),
                            List.of(
                                    e("cmd", "engine", "lance la partie", "starts the game"),
                                    e("input", "engine", "1 ligne par tick (stdin)", "1 line per tick (stdin)"),
                                    e("engine", "frame", "état de chaque place", "state of each seat"),
                                    e("frame", "beacon", "payload", "payload"),
                                    e("beacon", "text", "paquet map_data", "map_data packet"),
                                    e("text", "post", "pixels lus", "pixels read")))),
            new Branch("/mcdata whiteboard", 0xFF5CC8, Material.MAGENTA_CONCRETE,
                    "Tableau 64×48 partagé : les pixels voyagent par la balise, le shader le pose en 3D. "
                            + "Clic droit dessine, clic gauche gomme, F change la couleur.",
                    "Shared 64×48 board: the pixels travel through the beacon, the shader places it in 3D. Right-click draws, left-click erases, F changes the color.",
                    new Flow("Le serveur tient la toile, le shader la pose en 3D dans le décor.",
                            "The server holds the canvas, the shader places it in 3D in the scenery.", 5, 2,
                            List.of(
                                    n("tool", 0, 0, PLAYER, "Clic + outil", "bâton, brosse, seau, eau, breeze",
                                            "Click + tool", "stick, brush, bucket, water, breeze"),
                                    n("fkey", 1, 1, PLAYER, "Touche F", "couleur suivante",
                                            "F key", "next color"),
                                    n("ray", 1, 0, SERVER, "Rayon serveur", "pixel visé sur le plan du tableau",
                                            "Server ray", "aimed pixel on the board plane"),
                                    n("canvas", 2, 0, SERVER, "Toile 64×48", "16 couleurs, partagée",
                                            "64×48 canvas", "16 colors, shared"),
                                    n("brush", 2, 1, SERVER, "Pinceau du joueur", "couleur, outil, départ du trait",
                                            "Player's brush", "color, tool, line start"),
                                    n("payload", 3, 0, SERVER, "Payload", "4 bits/pixel + position + curseur",
                                            "Payload", "4 bits/pixel + position + cursor"),
                                    n("beacon", 4, 0, SERVER, "Balise", "carte 128×128 de données",
                                            "Beacon", "128×128 data map"),
                                    n("post", 4, 1, CLIENT, "Post effect tableau", "rayon caméra ∩ plan, depth buffer",
                                            "Whiteboard post effect", "camera ray ∩ plane, depth buffer")),
                            List.of(
                                    e("tool", "ray", "visée", "aim"),
                                    e("ray", "canvas", "pixels modifiés", "changed pixels"),
                                    e("fkey", "brush", "couleur", "color"),
                                    e("canvas", "payload", "toile", "canvas"),
                                    e("brush", "payload", "curseur", "cursor"),
                                    e("payload", "beacon", "chaque tick", "every tick"),
                                    e("beacon", "post", "client", "client")))),
            new Branch("/mcdata holo", 0x5CC8FF, Material.LIGHT_BLUE_CONCRETE,
                    "Schéma de construction en hologramme : bloc juste en vert, faux en rouge, "
                            + "à poser en surbrillance. Le xray le montre à travers le décor.",
                    "Building schematic as a hologram: right block in green, wrong in red, to place highlighted. Xray shows it through the scenery.",
                    new Flow("Le serveur compare le schéma au monde, le shader le dessine en hologramme.",
                            "The server compares the schematic with the world, the shader draws it as a hologram.", 5, 2,
                            List.of(
                                    n("cmd", 0, 0, PLAYER, "/mcdata holo", "preset, copy, here, layer, xray",
                                            "/mcdata holo", "preset, copy, here, layer, xray"),
                                    n("grid", 1, 0, SERVER, "Grille de voxels", "maison, tour, arche, sphère, copie",
                                            "Voxel grid", "house, tower, arch, sphere, copy"),
                                    n("world", 1, 1, SERVER, "Monde réel", "blocs déjà posés",
                                            "Real world", "blocks already placed"),
                                    n("cmp", 2, 0, SERVER, "Comparaison", "juste · faux · à poser",
                                            "Comparison", "right · wrong · to place"),
                                    n("payload", 3, 0, SERVER, "Payload", "origine, taille, couche, 4 bits/voxel",
                                            "Payload", "origin, size, layer, 4 bits/voxel"),
                                    n("beacon", 4, 0, SERVER, "Balise", "carte 128×128 de données",
                                            "Beacon", "128×128 data map"),
                                    n("post", 4, 1, CLIENT, "Post effect holo", "rayons dans la grille, xray",
                                            "Post effect holo", "rays through the grid, xray")),
                            List.of(
                                    e("cmd", "grid", "schéma", "schematic"),
                                    e("grid", "cmp", "voxels attendus", "expected voxels"),
                                    e("world", "cmp", "blocs lus", "blocks read"),
                                    e("cmp", "payload", "états", "states"),
                                    e("payload", "beacon", "chaque tick", "every tick"),
                                    e("beacon", "post", "client", "client")))),
            new Branch("/mcdata sonar", 0x4CFF6A, Material.LIME_CONCRETE,
                    "Une onde balaie le décor (depth buffer) ; mobs, joueurs et minerais "
                            + "apparaissent quand elle les touche, même derrière les murs.",
                    "A wave sweeps the scenery (depth buffer); mobs, players and ores appear when it reaches them, even behind walls.",
                    new Flow("Le serveur liste les cibles, le shader révèle chacune au passage de l'onde.",
                            "The server lists the targets, the shader reveals each one as the wave passes.", 5, 2,
                            List.of(
                                    n("cmd", 0, 0, PLAYER, "/mcdata sonar", "ping, mode, range",
                                            "/mcdata sonar", "ping, mode, range"),
                                    n("scan", 1, 0, SERVER, "Scan serveur", "entités + 128 minerais proches",
                                            "Server scan", "entities + 128 nearest ores"),
                                    n("wave", 1, 1, SERVER, "Horloge de l'onde", "cycle de 70 ticks",
                                            "Wave clock", "70-tick cycle"),
                                    n("payload", 2, 0, SERVER, "Payload", "rayon, portée, ≤ 64 cibles",
                                            "Payload", "radius, range, ≤ 64 targets"),
                                    n("beacon", 3, 0, SERVER, "Balise", "carte 128×128 de données",
                                            "Beacon", "128×128 data map"),
                                    n("post", 4, 0, CLIENT, "Post effect sonar", "onde, marqueurs, radar",
                                            "Post effect sonar", "wave, markers, radar"),
                                    n("depth", 4, 1, CLIENT, "Depth buffer", "distance de chaque pixel",
                                            "Depth buffer", "distance of each pixel")),
                            List.of(
                                    e("cmd", "scan", "mode, portée", "mode, range"),
                                    e("scan", "payload", "dx, dy, dz, type", "dx, dy, dz, type"),
                                    e("wave", "payload", "rayon", "radius"),
                                    e("payload", "beacon", "chaque tick", "every tick"),
                                    e("beacon", "post", "client", "client"),
                                    e("depth", "post", "géométrie", "geometry")))),
            new Branch("/mcdata probe", 0x2EE6D6, Material.CYAN_CONCRETE,
                    "Test du canal : la balise (cadres invisibles autour des yeux) porte compteur et "
                            + "angles de caméra que le shader affiche en bas à gauche.",
                    "Channel test: the beacon (invisible frames around the eyes) carries a counter and camera angles that the shader shows bottom-left.",
                    new Flow("Le canal de données nu : du serveur jusqu'aux pixels lus par le shader.",
                            "The bare data channel: from the server to the pixels read by the shader.", 5, 2,
                            List.of(
                                    n("cmd", 0, 0, PLAYER, "/mcdata probe", "on / off",
                                            "/mcdata probe", "on / off"),
                                    n("counter", 1, 0, SERVER, "Compteur", "+1 à chaque tick",
                                            "Counter", "+1 every tick"),
                                    n("beacon", 2, 0, SERVER, "Balise", "6 cadres invisibles autour des yeux",
                                            "Beacon", "6 invisible frames around the eyes"),
                                    n("vsh", 3, 0, CLIENT, "text.vsh", "reconnaît la signature de 4 texels",
                                            "text.vsh", "spots the 4-texel signature"),
                                    n("fsh", 4, 0, CLIENT, "text.fsh", "copie pixels + matrices caméra",
                                            "text.fsh", "copies pixels + camera matrices"),
                                    n("decode", 4, 1, CLIENT, "mcdata_decode", "état 64×64 de valeurs 16 bits",
                                            "mcdata_decode", "64×64 state of 16-bit values"),
                                    n("post", 3, 1, CLIENT, "Post effect probe", "affiche compteur et angles",
                                            "Post effect probe", "shows counter and angles")),
                            List.of(
                                    e("cmd", "counter", "on", "on"),
                                    e("counter", "beacon", "payload", "payload"),
                                    e("beacon", "vsh", "paquet map_data", "map_data packet"),
                                    e("vsh", "fsh", "quad en bas-gauche", "quad at bottom-left"),
                                    e("fsh", "decode", "pixels", "pixels"),
                                    e("decode", "post", "StateSampler", "StateSampler")))));
}
