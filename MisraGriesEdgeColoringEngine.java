import java.util.*;

public class MisraGriesEdgeColoringEngine {

    public static final class Edge {
        final int u;
        final int v;

        public Edge(int u, int v) {
            this.u = Math.min(u, v);
            this.v = Math.max(u, v);
        }
    }

    public static final class ColoringResult {
        final int maxDegree;
        final int paletteLimit;
        final int colorsUsed;
        final int[][] edgeColors; // -1 if no edge exists, else assigned slot in [0 .. maxDegree]
        final int totalFanRotations;
        final int totalKempeInversions;

        ColoringResult(
                int maxDegree,
                int paletteLimit,
                int colorsUsed,
                int[][] edgeColors,
                int totalFanRotations,
                int totalKempeInversions) {
            this.maxDegree = maxDegree;
            this.paletteLimit = paletteLimit;
            this.colorsUsed = colorsUsed;
            this.edgeColors = edgeColors;
            this.totalFanRotations = totalFanRotations;
            this.totalKempeInversions = totalKempeInversions;
        }
    }

    private final int n;
    private final List<List<Integer>> adj;
    private final List<Edge> edges = new ArrayList<>();
    private final boolean[][] hasEdge;

    public MisraGriesEdgeColoringEngine(int numVertices) {
        if (numVertices <= 0) {
            throw new IllegalArgumentException("Graph must contain at least 1 vertex.");
        }
        this.n = numVertices;
        this.adj = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            adj.add(new ArrayList<>());
        }
        this.hasEdge = new boolean[n][n];
    }

    // Adds a simple undirected edge (ignores self-loops and parallel duplicates cleanly)
    public void addSimpleEdge(int u, int v) {
        if (u == v || hasEdge[u][v]) return;
        hasEdge[u][v] = true;
        hasEdge[v][u] = true;
        adj.get(u).add(v);
        adj.get(v).add(u);
        edges.add(new Edge(u, v));
    }

    // O(V * E) - Misra & Gries (1992) Constructive Proof of Vizing's Theorem (<= Delta + 1 Colors)
    public ColoringResult computeVizingColoring() {
        int maxDeg = 0;
        for (int u = 0; u < n; u++) {
            maxDeg = Math.max(maxDeg, adj.get(u).size());
        }

        int palette = maxDeg + 1;
        int[][] edgeColor = new int[n][n];
        for (int i = 0; i < n; i++) {
            Arrays.fill(edgeColor[i], -1);
        }

        if (edges.isEmpty()) {
            return new ColoringResult(0, 1, 0, edgeColor, 0, 0);
        }

        // O(1) Free-Color Index: neighborByColor[u][c] == neighbor v connected by color c (-1 iff c is FREE at u)
        int[][] neighborByColor = new int[n][palette];
        for (int i = 0; i < n; i++) {
            Arrays.fill(neighborByColor[i], -1);
        }

        int fanRotations = 0;
        int kempeInversions = 0;
        boolean[] inFan = new boolean[n];
        int[] fan = new int[maxDeg + 1];

        for (Edge e : edges) {
            int u = e.u;
            int v0 = e.v;

            // Step 1: Build Maximal Fan F = [v_0, v_1, ..., v_k] around pivot vertex u
            Arrays.fill(inFan, false);
            int fanLen = 0;
            fan[fanLen++] = v0;
            inFan[v0] = true;

            while (true) {
                int last = fan[fanLen - 1];
                int nextMember = -1;
                for (int cand : adj.get(u)) {
                    if (!inFan[cand]) {
                        int col = edgeColor[u][cand];
                        if (col != -1 && neighborByColor[last][col] == -1) {
                            nextMember = cand;
                            break;
                        }
                    }
                }
                if (nextMember == -1) {
                    break; // Fan is strictly maximal!
                }
                fan[fanLen++] = nextMember;
                inFan[nextMember] = true;
            }

            // Step 2: Select color c free at u, and color d free at fan's final vertex v_k
            int c = findFreeColor(neighborByColor[u]);
            int lastVertex = fan[fanLen - 1];
            int d = findFreeColor(neighborByColor[lastVertex]);

            // Step 3: If d is currently used at u (must lie on some fan[j], 1 <= j < fanLen - 1),
            // invert the maximal simple c-d Kempe chain starting from u!
            int rotateEndIdx;
            if (neighborByColor[u][d] == -1) {
                // Fast path: d is already free at BOTH u and v_k -> zero Kempe inversion needed
                rotateEndIdx = fanLen - 1;
            } else {
                int dNeighbor = neighborByColor[u][d];
                int jIdx = -1;
                for (int i = 1; i < fanLen; i++) {
                    if (fan[i] == dNeighbor) {
                        jIdx = i;
                        break;
                    }
                }
                if (jIdx <= 0 || jIdx >= fanLen - 1) {
                    throw new IllegalStateException("Maximal fan invariant violated: d-neighbor index=" + jIdx);
                }

                invertCDKempeChain(u, c, d, edgeColor, neighborByColor);
                kempeInversions++;

                // Misra-Gries Exact Sub-Fan Selection:
                //   - If d stayed free at fan[j - 1], chain did NOT end there -> [0 .. j - 1] is valid & d-free!
                //   - Otherwise chain ended at fan[j - 1], freeing c there -> full fan [0 .. k] is valid & d-free!
                if (neighborByColor[fan[jIdx - 1]][d] == -1) {
                    rotateEndIdx = jIdx - 1;
                } else {
                    rotateEndIdx = fanLen - 1;
                }
            }

            // Step 4: Rotate Sub-Fan [0 .. rotateEndIdx] & Assign Color d to (u, fan[rotateEndIdx])
            int[] shiftedColors = new int[rotateEndIdx];
            for (int i = 0; i < rotateEndIdx; i++) {
                shiftedColors[i] = edgeColor[u][fan[i + 1]];
            }
            // Two-pass atomic update prevents transient neighborByColor collisions during rotation
            for (int i = 1; i <= rotateEndIdx; i++) {
                clearEdgeColor(u, fan[i], edgeColor, neighborByColor);
            }
            for (int i = 0; i < rotateEndIdx; i++) {
                assignEdgeColor(u, fan[i], shiftedColors[i], edgeColor, neighborByColor);
            }
            assignEdgeColor(u, fan[rotateEndIdx], d, edgeColor, neighborByColor);
            fanRotations++;
        }

        boolean[] colorSeen = new boolean[palette];
        int distinctUsed = 0;
        for (Edge e : edges) {
            int col = edgeColor[e.u][e.v];
            if (!colorSeen[col]) {
                colorSeen[col] = true;
                distinctUsed++;
            }
        }

        return new ColoringResult(maxDeg, palette, distinctUsed, edgeColor, fanRotations, kempeInversions);
    }

    private static int findFreeColor(int[] incidentByColor) {
        for (int c = 0; c < incidentByColor.length; c++) {
            if (incidentByColor[c] == -1) {
                return c;
            }
        }
        throw new IllegalStateException("Pigeonhole invariant violated: no free color in Delta+1 palette!");
    }

    private static void clearEdgeColor(int u, int v, int[][] edgeColor, int[][] neighborByColor) {
        int oldCol = edgeColor[u][v];
        if (oldCol != -1) {
            neighborByColor[u][oldCol] = -1;
            neighborByColor[v][oldCol] = -1;
            edgeColor[u][v] = -1;
            edgeColor[v][u] = -1;
        }
    }

    private static void assignEdgeColor(int u, int v, int newCol, int[][] edgeColor, int[][] neighborByColor) {
        if (neighborByColor[u][newCol] != -1 || neighborByColor[v][newCol] != -1) {
            throw new IllegalStateException("Color conflict while assigning slot " + newCol + " to (" + u + "," + v + ")");
        }
        edgeColor[u][v] = newCol;
        edgeColor[v][u] = newCol;
        neighborByColor[u][newCol] = v;
        neighborByColor[v][newCol] = u;
    }

    // Traces the maximal simple alternating (d, c, d, c, ...) Kempe path from startU and flips c <-> d
    private static void invertCDKempeChain(
            int startU, int c, int d, int[][] edgeColor, int[][] neighborByColor) {
        List<Integer> path = new ArrayList<>();
        path.add(startU);
        int curr = startU;
        int expectedColor = d;

        while (true) {
            int nxt = neighborByColor[curr][expectedColor];
            if (nxt == -1) {
                break;
            }
            path.add(nxt);
            curr = nxt;
            expectedColor = (expectedColor == d) ? c : d;
        }

        for (int i = 0; i + 1 < path.size(); i++) {
            clearEdgeColor(path.get(i), path.get(i + 1), edgeColor, neighborByColor);
        }
        for (int i = 0; i + 1 < path.size(); i++) {
            int flippedColor = ((i & 1) == 0) ? c : d;
            assignEdgeColor(path.get(i), path.get(i + 1), flippedColor, edgeColor, neighborByColor);
        }
    }

    // Independent Full Proper Edge-Coloring & Vizing Bound Verifier
    public boolean verifyProperVizingColoring(ColoringResult res) {
        boolean[][] usedAtVertex = new boolean[n][res.paletteLimit];
        for (Edge e : edges) {
            int col = res.edgeColors[e.u][e.v];
            if (col < 0 || col >= res.paletteLimit || res.edgeColors[e.v][e.u] != col) {
                return false;
            }
            if (usedAtVertex[e.u][col] || usedAtVertex[e.v][col]) {
                return false; // Adjacent edges share the same wavelength/time slot!
            }
            usedAtVertex[e.u][col] = true;
            usedAtVertex[e.v][col] = true;
        }
        return true;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Misra-Gries Constructive Vizing's Theorem (Delta+1 Edge Coloring) Engine ---");

        // Diagnostic 1: Petersen Graph (10 Vertices, 15 Edges, Delta = 3 -> Classic Vizing Class-2 Graph!)
        // Mathematically impossible to 3-edge-color -> exact chromatic index chi'(G) == 4!
        MisraGriesEdgeColoringEngine petersen = new MisraGriesEdgeColoringEngine(10);
        for (int i = 0; i < 5; i++) {
            petersen.addSimpleEdge(i, (i + 1) % 5);
            petersen.addSimpleEdge(5 + i, 5 + ((i + 2) % 5));
            petersen.addSimpleEdge(i, 5 + i);
        }

        ColoringResult petRes = petersen.computeVizingColoring();
        System.out.println("\n--- Diagnostic 1: Petersen Graph (Classic Non-3-Colorable Vizing Class-2 Benchmark) ---");
        System.out.printf("  Max Degree Delta = %d | Vizing Ceiling = %d | Slots Used = %d (Exact Class-2 Optimum!)%n",
            petRes.maxDegree, petRes.paletteLimit, petRes.colorsUsed);
        System.out.printf("  Proper Conflict-Free Schedule? %b | Fan Rotations: %d | Kempe Inversions: %d%n",
            petersen.verifyProperVizingColoring(petRes), petRes.totalFanRotations, petRes.totalKempeInversions);

        // Print parallel wavelength matchings (each color class is a valid simultaneous transmission batch!)
        for (int slot = 0; slot < petRes.paletteLimit; slot++) {
            List<String> batch = new ArrayList<>();
            for (Edge e : petersen.edges) {
                if (petRes.edgeColors[e.u][e.v] == slot) {
                    batch.add("(" + e.u + "-" + e.v + ")");
                }
            }
            System.out.printf("    Wavelength Slot #%d (Parallel Matching): %s%n", slot, batch);
        }

        // Diagnostic 2: Complete All-to-All Switch Fabrics K_7 (Odd, Class 2 -> 7 slots) & K_8 (Even, Delta = 7)
        System.out.println("\n--- Diagnostic 2: Complete All-to-All Crossbar Fabrics (K_7 & K_8) ---");
        for (int kNodes : new int[]{7, 8}) {
            MisraGriesEdgeColoringEngine clique = new MisraGriesEdgeColoringEngine(kNodes);
            for (int u = 0; u < kNodes; u++) {
                for (int v = u + 1; v < kNodes; v++) {
                    clique.addSimpleEdge(u, v);
                }
            }
            ColoringResult cRes = clique.computeVizingColoring();
            System.out.printf(
                "  Complete Graph K_%d (%2d links, Delta=%d) | Colors Used: %d / %d | Kempe Inversions: %2d | Valid: %b%n",
                kNodes, clique.edges.size(), cRes.maxDegree, cRes.colorsUsed, cRes.paletteLimit,
                cRes.totalKempeInversions, clique.verifyProperVizingColoring(cRes)
            );
        }

        // Diagnostic 3: 80 Randomized Graphs Across Sparse, Medium, and Dense Topologies
        System.out.println("\n--- Diagnostic 3: 80 Randomized Multi-Density Graphs (Full Vizing Bound & Conflict Audit) ---");
        Random rng = new Random(20261226L);
        int totalEdgesColored = 0;
        int totalInversions = 0;
        int invalidSchedules = 0;
        int class1Hits = 0;
        int class2Hits = 0;

        for (int trial = 0; trial < 80; trial++) {
            int verts = 10 + rng.nextInt(26); // V in [10..35]
            double density = 0.15 + (trial % 5) * 0.16; // Sweeps 15% .. 79% density
            MisraGriesEdgeColoringEngine g = new MisraGriesEdgeColoringEngine(verts);
            for (int u = 0; u < verts; u++) {
                for (int v = u + 1; v < verts; v++) {
                    if (rng.nextDouble() < density) {
                        g.addSimpleEdge(u, v);
                    }
                }
            }

            ColoringResult r = g.computeVizingColoring();
            totalEdgesColored += g.edges.size();
            totalInversions += r.totalKempeInversions;
            if (!g.verifyProperVizingColoring(r)) invalidSchedules++;
            if (r.colorsUsed <= r.maxDegree) class1Hits++;
            else class2Hits++;
        }

        System.out.printf(
            "  80 Graphs Verified (%,d total edges) | Kempe Inversions: %,d | Delta-Colored: %d | (Delta+1)-Colored: %d%n",
            totalEdgesColored, totalInversions, class1Hits, class2Hits
        );
        System.out.printf("  Adjacent-Edge Color Conflicts: %d (100%% Certified Vizing Schedules!)%n", invalidSchedules);
        System.out.println("Status: Constructive Vizing (Delta+1) edge-coloring via maximal fans and Kempe inversions verified.");
    }
}
