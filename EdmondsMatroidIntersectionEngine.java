import java.util.*;

public class EdmondsMatroidIntersectionEngine {

    public static class ColoredEdge {
        final int id;
        final int u;
        final int v;
        final int color; // Represents vendor, optical wavelength, or power domain

        public ColoredEdge(int id, int u, int v, int color) {
            this.id = id;
            this.u = u;
            this.v = v;
            this.color = color;
        }
    }

    public static class IntersectionResult {
        final List<ColoredEdge> chosenEdges;
        final int dualGraphicRank;   // r1(E \ U)
        final int dualPartitionRank; // r2(U)
        final int augmentations;

        public IntersectionResult(
                List<ColoredEdge> chosenEdges, int dualGraphicRank, int dualPartitionRank, int augmentations) {
            this.chosenEdges = chosenEdges;
            this.dualGraphicRank = dualGraphicRank;
            this.dualPartitionRank = dualPartitionRank;
            this.augmentations = augmentations;
        }

        public boolean isDualCertificateExact() {
            return chosenEdges.size() == (dualGraphicRank + dualPartitionRank);
        }
    }

    private final int numVertices;
    private final int[] colorCaps;
    private final List<ColoredEdge> edges = new ArrayList<>();

    public EdmondsMatroidIntersectionEngine(int numVertices, int[] colorCaps) {
        if (numVertices <= 0 || colorCaps == null || colorCaps.length == 0) {
            throw new IllegalArgumentException("Invalid vertex count or color capacity vector.");
        }
        this.numVertices = numVertices;
        this.colorCaps = Arrays.copyOf(colorCaps, colorCaps.length);
    }

    public void addLink(int u, int v, int color) {
        if (u == v) return; // Self-loops are circuits in Graphic Matroid M1 (never independent)
        if (color < 0 || color >= colorCaps.length) {
            throw new IllegalArgumentException("Color index out of bounds: " + color);
        }
        edges.add(new ColoredEdge(edges.size(), u, v, color));
    }

    // O(r^2 * |E|) - Edmonds' Matroid Intersection (Graphic Matroid M1 intersect Partition Matroid M2)
    public IntersectionResult solveMaximumCommonIndependentSet() {
        int m = edges.size();
        int numColors = colorCaps.length;
        boolean[] inI = new boolean[m];
        int augmentations = 0;

        while (true) {
            // 1. Build rooted forest metadata for current independent set I (O(V))
            List<List<int[]>> forestAdj = new ArrayList<>(numVertices);
            for (int i = 0; i < numVertices; i++) {
                forestAdj.add(new ArrayList<>());
            }

            int[] colorUsed = new int[numColors];
            List<List<Integer>> chosenByColor = new ArrayList<>(numColors);
            for (int c = 0; c < numColors; c++) {
                chosenByColor.add(new ArrayList<>());
            }

            for (int eId = 0; eId < m; eId++) {
                if (inI[eId]) {
                    ColoredEdge e = edges.get(eId);
                    forestAdj.get(e.u).add(new int[]{e.v, eId});
                    forestAdj.get(e.v).add(new int[]{e.u, eId});
                    colorUsed[e.color]++;
                    chosenByColor.get(e.color).add(eId);
                }
            }

            int[] comp = new int[numVertices];
            int[] depth = new int[numVertices];
            int[] parentV = new int[numVertices];
            int[] parentEdge = new int[numVertices];
            Arrays.fill(comp, -1);
            Arrays.fill(parentV, -1);
            Arrays.fill(parentEdge, -1);

            int compId = 0;
            ArrayDeque<Integer> treeQ = new ArrayDeque<>();
            for (int root = 0; root < numVertices; root++) {
                if (comp[root] != -1) continue;
                comp[root] = compId;
                depth[root] = 0;
                treeQ.add(root);

                while (!treeQ.isEmpty()) {
                    int curr = treeQ.poll();
                    for (int[] adj : forestAdj.get(curr)) {
                        int nxt = adj[0];
                        int edgeId = adj[1];
                        if (comp[nxt] == -1) {
                            comp[nxt] = compId;
                            depth[nxt] = depth[curr] + 1;
                            parentV[nxt] = curr;
                            parentEdge[nxt] = edgeId;
                            treeQ.add(nxt);
                        }
                    }
                }
                compId++;
            }

            // 2. Construct X1, X2, and M1-exchange edges (y -> x for every y on the tree path of x)
            boolean[] isX1 = new boolean[m];
            boolean[] isX2 = new boolean[m];
            List<List<Integer>> m1ExchangeAdj = new ArrayList<>(m);
            for (int i = 0; i < m; i++) {
                m1ExchangeAdj.add(new ArrayList<>());
            }

            for (int eId = 0; eId < m; eId++) {
                if (inI[eId]) continue;
                ColoredEdge e = edges.get(eId);

                if (colorUsed[e.color] < colorCaps[e.color]) {
                    isX2[eId] = true;
                }

                if (comp[e.u] != comp[e.v]) {
                    isX1[eId] = true;
                } else {
                    // Climb unique forest path between e.u and e.v to register y -> eId M1-exchange arcs
                    int a = e.u;
                    int b = e.v;
                    while (depth[a] > depth[b]) {
                        m1ExchangeAdj.get(parentEdge[a]).add(eId);
                        a = parentV[a];
                    }
                    while (depth[b] > depth[a]) {
                        m1ExchangeAdj.get(parentEdge[b]).add(eId);
                        b = parentV[b];
                    }
                    while (a != b) {
                        m1ExchangeAdj.get(parentEdge[a]).add(eId);
                        m1ExchangeAdj.get(parentEdge[b]).add(eId);
                        a = parentV[a];
                        b = parentV[b];
                    }
                }
            }

            // 3. Shortest Augmenting Path BFS in Exchange Graph D(I) from X1 to X2
            boolean[] visited = new boolean[m];
            int[] prev = new int[m];
            Arrays.fill(prev, -1);
            ArrayDeque<Integer> bfsQ = new ArrayDeque<>();
            int target = -1;

            for (int eId = 0; eId < m; eId++) {
                if (isX1[eId]) {
                    visited[eId] = true;
                    if (isX2[eId]) {
                        target = eId; // Length-0 direct augmentation
                        break;
                    }
                    bfsQ.add(eId);
                }
            }

            while (target == -1 && !bfsQ.isEmpty()) {
                int curr = bfsQ.poll();
                if (!inI[curr]) {
                    // M2-exchange arcs (x -> y): x has saturated color, so swap with any y in I of same color
                    int c = edges.get(curr).color;
                    for (int y : chosenByColor.get(c)) {
                        if (!visited[y]) {
                            visited[y] = true;
                            prev[y] = curr;
                            bfsQ.add(y);
                        }
                    }
                } else {
                    // M1-exchange arcs (y -> x): removing y breaks the fundamental cycle of x
                    for (int x : m1ExchangeAdj.get(curr)) {
                        if (!visited[x]) {
                            visited[x] = true;
                            prev[x] = curr;
                            if (isX2[x]) {
                                target = x;
                                break;
                            }
                            bfsQ.add(x);
                        }
                    }
                }
            }

            // 4. Termination: No augmenting path exists -> Compute Edmonds' Min-Max Duality Certificate!
            if (target == -1) {
                List<ColoredEdge> finalSet = new ArrayList<>();
                for (int eId = 0; eId < m; eId++) {
                    if (inI[eId]) finalSet.add(edges.get(eId));
                }
                int r1ComplementU = computeGraphicRank(visited, false); // r1(E \ U)
                int r2ReachableU = computePartitionRank(visited, true); // r2(U)
                return new IntersectionResult(finalSet, r1ComplementU, r2ReachableU, augmentations);
            }

            // Toggle membership along the shortest augmenting path -> strictly increases |I| by +1
            for (int node = target; node != -1; node = prev[node]) {
                inI[node] = !inI[node];
            }
            augmentations++;
        }
    }

    // Computes Graphic Matroid Rank r1(S) = maximum forest size using strictly edges in S
    private int computeGraphicRank(boolean[] visitedMask, boolean takeVisited) {
        int[] dsu = new int[numVertices];
        for (int i = 0; i < numVertices; i++) dsu[i] = i;

        int rank = 0;
        for (int eId = 0; eId < edges.size(); eId++) {
            if (visitedMask[eId] != takeVisited) continue;
            ColoredEdge e = edges.get(eId);
            int ru = findRoot(dsu, e.u);
            int rv = findRoot(dsu, e.v);
            if (ru != rv) {
                dsu[ru] = rv;
                rank++;
            }
        }
        return rank;
    }

    // Computes Partition Matroid Rank r2(S) = sum_c min(cap[c], count_in_S[c])
    private int computePartitionRank(boolean[] visitedMask, boolean takeVisited) {
        int[] counts = new int[colorCaps.length];
        for (int eId = 0; eId < edges.size(); eId++) {
            if (visitedMask[eId] == takeVisited) {
                counts[edges.get(eId).color]++;
            }
        }
        int rank = 0;
        for (int c = 0; c < colorCaps.length; c++) {
            rank += Math.min(colorCaps[c], counts[c]);
        }
        return rank;
    }

    private static int findRoot(int[] dsu, int x) {
        while (dsu[x] != x) {
            dsu[x] = dsu[dsu[x]];
            x = dsu[x];
        }
        return x;
    }

    // Independent validity verifier for both M1 (acyclic) and M2 (color quotas)
    public boolean verifyFeasibility(List<ColoredEdge> subset) {
        int[] dsu = new int[numVertices];
        for (int i = 0; i < numVertices; i++) dsu[i] = i;
        int[] counts = new int[colorCaps.length];

        for (ColoredEdge e : subset) {
            if (++counts[e.color] > colorCaps[e.color]) return false;
            int ru = findRoot(dsu, e.u);
            int rv = findRoot(dsu, e.v);
            if (ru == rv) return false; // Cycle detected!
            dsu[ru] = rv;
        }
        return true;
    }

    // Exhaustive O(2^M) small-instance oracle to double-verify global optimality
    private int bruteForceMaxIntersectionOracle() {
        int m = edges.size();
        int totalMasks = 1 << m;
        int best = 0;
        int[] dsu = new int[numVertices];
        int[] counts = new int[colorCaps.length];

        for (int mask = 1; mask < totalMasks; mask++) {
            int bits = Integer.bitCount(mask);
            if (bits <= best) continue;

            for (int i = 0; i < numVertices; i++) dsu[i] = i;
            Arrays.fill(counts, 0);
            boolean valid = true;

            for (int eId = 0; eId < m; eId++) {
                if (((mask >>> eId) & 1) == 0) continue;
                ColoredEdge e = edges.get(eId);
                if (++counts[e.color] > colorCaps[e.color]) {
                    valid = false;
                    break;
                }
                int ru = findRoot(dsu, e.u);
                int rv = findRoot(dsu, e.v);
                if (ru == rv) {
                    valid = false;
                    break;
                }
                dsu[ru] = rv;
            }
            if (valid) best = bits;
        }
        return best;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Edmonds' Matroid Intersection (Graphic intersect Partition) Engine ---");

        // Diagnostic 1: Greedy-Trap 5-Node Multi-Vendor Optical Network
        // Vendor Quotas: Color 0 (Vendor A) <= 1, Color 1 (Vendor B) <= 1, Color 2 (Vendor C) <= 2
        // Naive greedy picking (0-1, Color 0) blocks reaching a full 4-edge spanning tree!
        EdmondsMatroidIntersectionEngine fabric = new EdmondsMatroidIntersectionEngine(5, new int[]{1, 1, 2});
        fabric.addLink(0, 1, 0);
        fabric.addLink(1, 2, 0);
        fabric.addLink(0, 2, 1);
        fabric.addLink(2, 3, 1);
        fabric.addLink(0, 1, 2);
        fabric.addLink(3, 4, 2);
        fabric.addLink(2, 4, 0);

        IntersectionResult res = fabric.solveMaximumCommonIndependentSet();
        System.out.println("\n--- Diagnostic 1: Multi-Vendor Optical Spanning Tree & Min-Max Duality Certificate ---");
        System.out.printf("  Max Common Independent Set |I*| : %d edges (in %d augmentations)%n",
            res.chosenEdges.size(), res.augmentations);
        System.out.printf("  Edmonds Min-Max Proof           : r1(E\\U)=%d + r2(U)=%d == %d (Exact Certificate: %b)%n",
            res.dualGraphicRank, res.dualPartitionRank, res.chosenEdges.size(), res.isDualCertificateExact());
        System.out.printf("  Both Matroids Verified Valid?   : %b%n", fabric.verifyFeasibility(res.chosenEdges));
        for (ColoredEdge e : res.chosenEdges) {
            System.out.printf("    -> Selected Link #%d: Node %d -- Node %d [Vendor Domain %d]%n",
                e.id, e.u, e.v, e.color);
        }

        // Diagnostic 2: 60 Randomized Dense Multi-Domain Graphs vs Exact 2^M Brute-Force Oracle + Duality Proofs
        System.out.println("\n--- Diagnostic 2: 60 Randomized Graphs vs 2^M Oracle & Polynomial Min-Max Certificates ---");
        Random rng = new Random(20261212L);
        int oracleMismatches = 0;
        int certFailures = 0;
        int feasibilityFailures = 0;

        for (int trial = 0; trial < 60; trial++) {
            int verts = 7;
            int[] caps = {1 + rng.nextInt(2), 1 + rng.nextInt(2), 1 + rng.nextInt(2), 1 + rng.nextInt(2)};
            EdmondsMatroidIntersectionEngine stress = new EdmondsMatroidIntersectionEngine(verts, caps);

            for (int e = 0; e < 14; e++) {
                int u = rng.nextInt(verts);
                int v = rng.nextInt(verts);
                while (v == u) v = rng.nextInt(verts);
                stress.addLink(u, v, rng.nextInt(caps.length));
            }

            IntersectionResult stressRes = stress.solveMaximumCommonIndependentSet();
            int exactOracle = stress.bruteForceMaxIntersectionOracle();

            if (stressRes.chosenEdges.size() != exactOracle) oracleMismatches++;
            if (!stressRes.isDualCertificateExact()) certFailures++;
            if (!stress.verifyFeasibility(stressRes.chosenEdges)) feasibilityFailures++;
        }

        System.out.printf(
            "  60 Graphs Verified | Oracle Mismatches: %d | Min-Max Cert Failures: %d | Feasibility Failures: %d%n",
            oracleMismatches, certFailures, feasibilityFailures
        );
        System.out.println("Status: Simultaneous graphic-acyclicity and vendor-quota optimization solved with exact duality certificates.");
    }
}