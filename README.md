# MCDATA

Canal de données universel par les cartes pour Minecraft (Paper 26.3+) : le serveur envoie des
données quelconques aux clients **uniquement par des paquets de cartes** (rien n'est écrit dans le
monde), et les **shaders du resource pack les relisent** dans un coin fixe de l'écran.

Ce plugin est l'infrastructure commune. Par-dessus, des **POC** (preuves de concept) branchent leurs
propres données et leur propre post-effect :

| POC | Commande | Ce qu'il fait |
|-----|----------|---------------|
| `probe` | `/mcdata probe on` | Test du canal : compteur et angles de la caméra affichés en bas à gauche |
| `video` | `/mcdata video play <url> [normal\|data] [wan\|lan]` | Écran virtuel (mcmm et post-effects de VMC : n'existe que si VMC est installé). Le **mode data** pose 3 coussins lumineux devant l'écran, à la bonne distance, pour que les joueurs sachent où se placer |
| `holo` | `/mcdata holo [preset <house\|tower\|arch\|sphere>\|copy [rayon]\|here\|layer <all\|y>\|xray]` | Schéma holographique 3D (façon Litematica, sans mod) : bloc correct en vert, mauvais bloc en rouge, x-ray à travers le décor |
| `sonar` | `/mcdata sonar [ping\|mode <all\|mobs\|ores>\|range <16..64>]` | Onde sonar sur le décor, marqueurs de joueurs, mobs et minerais à travers les murs |
| `whiteboard` | `/mcdata whiteboard [place\|color <nom\|0-15>\|size <1-3>\|clear]` | Tableau blanc partagé de 64x48 : clic droit pour dessiner, clic gauche pour gommer, F change la couleur. Bâton = pixel, brosse = disque, seau = remplissage, seau d'eau = tout effacer, baguette de breeze = trait en 2 clics (outils donnés près du tableau) |
| `pcm` | `/mcdata pcm play <url\|fichier> [voix 1-48] [all]`, `stop`, `gain <x>`, `status` | Audio sans mod : FFT côté serveur à chaque tick, rejouée avec des grains de 100 ms du pack (16 sinusoïdes, 6 bandes de bruit) via `playSound`. Son « vocodeur ». Moteur et grains = ceux de VMC : ce POC n'existe que si VMC est installé |

## Comment ça marche

```
serveur ──paquets de cartes──▶ client ──core shader (text.vsh/fsh)──▶ balise dans le coin bas gauche
                                                                  ──shader de post-effect──▶ lit les pixels
```

1. **Balise** : 4 item frames lumineuses invisibles autour des yeux du joueur, qui portent toutes la
   même carte 128×128. Le core shader `text.vsh` reconnaît la balise à sa signature de 4 texels et la
   déplace en bas à gauche de l'écran ; `text.fsh` la recopie au pixel près, avec la `ModelViewMat`
   (rotation de la caméra).
2. **Encodage** : chaque texel porte un quartet (4 bits), parmi 16 couleurs de carte vanilla fixes.
   Disposition : texels 0-3 = signature, 4-27 = en-tête (compteur, yaw, pitch), 28+ = données.
3. **Post-effect** : envoyé à chaque joueur par la commande vanilla `/posteffect` (26.3+). Le shader
   lit les pixels de la balise à des positions fixes et dessine ce que veut le POC.

## Plugins hébergés, et VMC à part

MCDATA héberge aussi DOOMMC (`ovh.futiax.doommc`) : `/doom [on|off|coop|arena|join|leave]` et
`/doomprobe`, permission `doommc.use`.

La vidéo est le plugin **VMC** ([Futiax/VMC](https://github.com/Futiax/VMC)) : `/video`, `/stream`,
`/photo`, `/vmc`, `/seat`, `/slots` et le son des vidéos. Il s'installe à part et n'est pas
obligatoire ; sans lui, `/mcdata video` et `/mcdata pcm` n'existent pas (ils prennent son `mcmm`,
ses post-effects, ses grains et son moteur de son).
Chaque plugin pousse son propre resource pack : les deux contiennent le **même**
`core/text.vsh` et `core/text.fsh` (balise et fog), à garder identiques.

## Prérequis

- **Serveur** : Paper 26.3 (ou compatible) et Java 21
- Le plugin [**PacketEvents**](https://modrinth.com/plugin/packetevents) (>= 2.11.2)
- Optionnel : le plugin [VMC](https://github.com/Futiax/VMC) pour `/mcdata video` et `/mcdata pcm`
- `/doom` : le WAD Freedoom avec lequel le pack a été généré (`wad:` dans config.yml, paquet `freedoom`)
- Les joueurs doivent accepter le resource pack (téléchargé par défaut depuis sa release GitHub `pack-<id>`, ou servi par le plugin avec `resource-pack-selfhost: true`)

## Commandes

```
/mcdata list                                              : lister les POC enregistrés
/mcdata explain                                           : schéma en étoile des commandes ; cliquer une commande ouvre ses flux de données, cliquer un bloc montre son code
/mcdata <poc> on|off [joueur]                             : lancer ou arrêter un POC
/mcdata video play <url> [normal|data] [wan|lan] [joueur] : lire une vidéo (décodée en direct par mcmm)
/mcdata video stop [joueur]                               : arrêter la vidéo
/mcdata holo|sonar|whiteboard|pcm <sous-commande>         : réglages de ces POC (Tab pour la liste)
/mcdata stop [joueur]                                     : arrêter tous les POC d'un joueur
/mcdata lang <en|fr>                                      : langue des messages (config `language`, anglais par défaut)
```

Le POC `video` lance le binaire natif `mcmm` (celui de VMC, ou `mcmm-path`) comme
sous-processus, lit les images de son flux et les envoie à l'écran virtuel. En mode `data`, il pose
aussi **3 coussins lumineux** devant l'écran, à la distance de lecture idéale.

## Ajouter un POC

Implémente `ovh.futiax.mcdata.poc.Poc`, enregistre-le dans `McData.onEnable()`, et ajoute un JSON de
post-effect et un fragment shader dans `pack/`. Le canal de la balise tourne déjà : il suffit de lui
donner des données.

## Compilation

```bash
./build.sh        # augmente la version, construit pack.zip, installe ../VMC (VMC_DIR=...) puis compile avec Maven
make server       # copie le jar dans server/plugins/
make engine       # recompile le moteur Doom (native/) dans le jar
make level        # régénère les données du niveau E1M1 du pack depuis le WAD Freedoom
```

Sous licence GPL v3.
