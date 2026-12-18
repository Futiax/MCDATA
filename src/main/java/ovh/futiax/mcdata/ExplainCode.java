package ovh.futiax.mcdata;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Clic sur un bloc d'un graphe de /mcdata explain : extrait du code qui fait ce travail.
// Les sources lues sont embarquees dans le jar sous explain-src/ (voir pom.xml) : java/... pour le
// plugin, native/ pour le moteur Doom, shaders/ pour le pack.
// Une reference = fichier + ancre (debut d'une ligne, espaces ignores) ; l'extrait commence a la
// premiere ligne qui contient l'ancre.
final class ExplainCode {

    private ExplainCode() {
    }

    record Ref(String path, String anchor) {
        String fileName() {
            return path.substring(path.lastIndexOf('/') + 1);
        }
    }

    record Snippet(Ref ref, int firstLine, List<String> lines) {}

    static final int MAX_LINES = 18;
    static final int MAX_COLS = 92;

    private static final String J = "java/ovh/futiax/";
    private static final String M = J + "mcdata/", D = J + "doommc/";
    private static final String ENGINE = "native/doommc_engine.c";
    private static final String POST = "shaders/post/", TEXT_VSH = "shaders/core/text.vsh",
            TEXT_FSH = "shaders/core/text.fsh";

    // cle : "<commande de la branche>/<id du noeud>", "center/<id>" pour la vue d'ensemble
    private static final Map<String, Ref> REFS = new HashMap<>();

    private static void ref(String flow, String node, String path, String anchor) {
        REFS.put(flow + "/" + node, new Ref(path, anchor));
    }

    static {
        String f = "center";
        ref(f, "plugin", M + "McData.java", "public void onEnable()");
        ref(f, "beacon", M + "channel/Beacon.java", "private static void spawn(");
        ref(f, "text", TEXT_VSH, "bool isBeacon()");
        ref(f, "decode", POST + "mcdata_decode.fsh", "void main()");
        ref(f, "posts", M + "PostEffects.java", "public void apply(");

        f = "/doom";
        ref(f, "cmd", D + "DoomCommand.java", "private boolean start(");
        ref(f, "input", D + "DoomGames.java", "static int buttons(");
        ref(f, "engine", ENGINE, "static void run_tic(");
        ref(f, "frame", ENGINE, "static void write_state(");
        ref(f, "beacon", D + "EngineProcess.java", "private void readFrames(");
        ref(f, "text", TEXT_VSH, "bool isBeacon()");
        ref(f, "post", POST + "doom_view.fsh", "void main()");

        f = "/mcdata whiteboard";
        ref(f, "tool", M + "poc/WhiteboardPoc.java", "public void onInteract(");
        ref(f, "fkey", M + "poc/WhiteboardPoc.java", "public void onSwapHands(");
        ref(f, "ray", M + "poc/WhiteboardPoc.java", "private int[] raycastBoard(");
        ref(f, "canvas", M + "poc/WhiteboardPoc.java", "private void floodFill(");
        ref(f, "brush", M + "poc/WhiteboardPoc.java", "static int toolFor(");
        ref(f, "payload", M + "poc/WhiteboardPoc.java", "private int[] encodePayload(");
        ref(f, "beacon", M + "channel/BeaconChannel.java", "public synchronized void start(");
        ref(f, "post", POST + "mcdata_whiteboard.fsh", "void main()");

        f = "/mcdata holo";
        ref(f, "cmd", M + "poc/HoloPoc.java", "public boolean onSubCommand(");
        ref(f, "grid", M + "poc/HoloPoc.java", "private static Schematic buildPreset(");
        ref(f, "world", M + "poc/HoloPoc.java", "public void copyAround(");
        ref(f, "cmp", M + "poc/HoloPoc.java", "Material actual = w.getBlockAt(");
        ref(f, "payload", M + "poc/HoloPoc.java", "private int[] encodePayload(");
        ref(f, "beacon", M + "channel/BeaconChannel.java", "public synchronized void start(");
        ref(f, "post", POST + "mcdata_holo.fsh", "void main()");

        f = "/mcdata sonar";
        ref(f, "cmd", M + "poc/SonarPoc.java", "public boolean onSubCommand(");
        ref(f, "scan", M + "poc/SonarPoc.java", "private static List<Target> scanOres(");
        ref(f, "wave", M + "poc/SonarPoc.java", "float progress = (float) st.pulseTick");
        ref(f, "payload", M + "poc/SonarPoc.java", "private int[] encodePayload(");
        ref(f, "beacon", M + "channel/BeaconChannel.java", "public synchronized void start(");
        ref(f, "post", POST + "mcdata_sonar.fsh", "void main()");
        ref(f, "depth", POST + "mcdata_sonar.fsh", "float depth = texelFetch(MainDepthSampler");

        f = "/mcdata probe";
        ref(f, "cmd", M + "poc/ProbePoc.java", "public void start(");
        ref(f, "counter", M + "channel/BeaconChannel.java", "int[] counter = {0};");
        ref(f, "beacon", M + "channel/Beacon.java", "private static void spawn(");
        ref(f, "vsh", TEXT_VSH, "bool isBeacon()");
        ref(f, "fsh", TEXT_FSH, "void main()");
        ref(f, "decode", POST + "mcdata_decode.fsh", "void main()");
        ref(f, "post", POST + "mcdata_probe.fsh", "void main()");
    }

    static Ref find(String flowKey, String nodeId) {
        return REFS.get(flowKey + "/" + nodeId);
    }

    static Iterable<Ref> all() {
        return REFS.values();
    }

    private static final Map<String, List<String>> FILES = new ConcurrentHashMap<>();

    // null si le fichier ou l'ancre est introuvable
    static Snippet load(McData plugin, Ref ref) {
        List<String> file = FILES.computeIfAbsent(ref.path(), p -> read(plugin, p));
        if (file.isEmpty()) {
            return null;
        }
        int start = -1;
        for (int i = 0; i < file.size(); i++) {
            if (file.get(i).contains(ref.anchor())) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            return null;
        }
        // remonte sur le commentaire juste au-dessus (2 lignes au plus)
        int from = start;
        while (from > 0 && start - from < 2 && isComment(file.get(from - 1))) {
            from--;
        }
        int to = Math.min(file.size(), from + MAX_LINES);
        List<String> lines = new ArrayList<>(file.subList(from, to));
        // indentation commune retiree
        int indent = Integer.MAX_VALUE;
        for (String l : lines) {
            if (!l.isBlank()) {
                indent = Math.min(indent, l.length() - l.stripLeading().length());
            }
        }
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i).replace("\t", "    ");
            l = l.length() >= indent ? l.substring(Math.min(indent, l.length())) : l.strip();
            if (l.length() > MAX_COLS) {
                l = l.substring(0, MAX_COLS - 1) + "…";
            }
            lines.set(i, l);
        }
        return new Snippet(ref, from + 1, lines);
    }

    private static boolean isComment(String l) {
        String s = l.strip();
        return s.startsWith("//") || s.startsWith("/*") || s.startsWith("*");
    }

    private static List<String> read(McData plugin, String path) {
        try (InputStream in = plugin.getResource("explain-src/" + path)) {
            if (in == null) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) {
                    out.add(l);
                }
            }
            return out;
        } catch (IOException e) {
            return List.of();
        }
    }

    // ---------------------------------------------------------------- coloration

    private static final TextColor C_TEXT = TextColor.color(0xD4D4D4), C_NUM_LINE = TextColor.color(0x6E7681),
            C_COMMENT = TextColor.color(0x6A9955), C_STRING = TextColor.color(0xCE9178),
            C_KEYWORD = TextColor.color(0x569CD6), C_NUMBER = TextColor.color(0xB5CEA8),
            C_TYPE = TextColor.color(0x4EC9B0);

    private static final Set<String> KEYWORDS = Set.of(
            "public", "private", "protected", "static", "final", "void", "int", "long", "double", "float",
            "boolean", "byte", "short", "char", "if", "else", "for", "while", "do", "return", "new", "switch",
            "case", "default", "break", "continue", "try", "catch", "finally", "throw", "throws", "synchronized",
            "this", "null", "true", "false", "record", "var", "class", "import", "instanceof",
            // C / GLSL
            "const", "unsigned", "struct", "uint8_t", "uint16_t", "uint32_t", "uint64_t", "int16_t", "int32_t",
            "int64_t", "size_t", "inline", "sizeof", "uniform", "in", "out", "layout", "vec2", "vec3", "vec4",
            "ivec2", "ivec3", "ivec4", "mat4", "sampler2D", "bool", "uint", "flat", "discard");

    static Component render(Snippet s) {
        TextComponent.Builder b = Component.text();
        b.append(Component.text(s.ref().path(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" : " + s.firstLine(), NamedTextColor.GOLD));
        int width = String.valueOf(s.firstLine() + s.lines().size()).length();
        boolean inBlock = false;
        for (int i = 0; i < s.lines().size(); i++) {
            String num = String.valueOf(s.firstLine() + i);
            b.appendNewline().append(Component.text(" ".repeat(width - num.length()) + num + "  ", C_NUM_LINE));
            String line = s.lines().get(i);
            String st = line.strip();
            if (inBlock || st.startsWith("/*") || st.startsWith("*") || st.startsWith("//")) {
                b.append(Component.text(line, C_COMMENT));
                if (st.startsWith("/*")) {
                    inBlock = true;
                }
                if (line.contains("*/")) {
                    inBlock = false;
                }
                continue;
            }
            colorLine(b, line);
        }
        return b.build();
    }

    private static void colorLine(TextComponent.Builder b, String line) {
        int i = 0, n = line.length();
        StringBuilder plain = new StringBuilder();
        while (i < n) {
            char c = line.charAt(i);
            if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') {
                flush(b, plain);
                b.append(Component.text(line.substring(i), C_COMMENT));
                return;
            }
            if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n && line.charAt(j) != c) {
                    j += line.charAt(j) == '\\' ? 2 : 1;
                }
                j = Math.min(n, j + 1);
                flush(b, plain);
                b.append(Component.text(line.substring(i, j), C_STRING));
                i = j;
                continue;
            }
            if (Character.isJavaIdentifierStart(c)) {
                int j = i;
                while (j < n && Character.isJavaIdentifierPart(line.charAt(j))) {
                    j++;
                }
                String w = line.substring(i, j);
                TextColor col = KEYWORDS.contains(w) ? C_KEYWORD
                        : Character.isUpperCase(w.charAt(0)) && w.length() > 1 && !w.equals(w.toUpperCase())
                        ? C_TYPE : null;
                if (col != null) {
                    flush(b, plain);
                    b.append(Component.text(w, col));
                } else {
                    plain.append(w);
                }
                i = j;
                continue;
            }
            if (Character.isDigit(c)) {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '.')) {
                    j++;
                }
                flush(b, plain);
                b.append(Component.text(line.substring(i, j), C_NUMBER));
                i = j;
                continue;
            }
            plain.append(c);
            i++;
        }
        flush(b, plain);
    }

    private static void flush(TextComponent.Builder b, StringBuilder plain) {
        if (!plain.isEmpty()) {
            b.append(Component.text(plain.toString(), C_TEXT));
            plain.setLength(0);
        }
    }
}
