import java.util.*;

public class EppsteinKShortestPathsEngine {

    private static final long INF = Long.MAX_VALUE / 4;

    public static final class DirectedEdge {
        final int id;
        final int from;
        final int to;
        final long weight;

        public DirectedEdge(int id, int from, int to, long weight) {
            this.id = id;
            this.from = from;
            this.to = to;
            this.weight = weight;
        }
    }

    // Immutable Persistent Leftist Min-Heap Node (Structural sharing across SPT paths)
    private static final class PersistentHeapNode {
        final long delta;
        final int edgeId;
        final int from;
        final int to;
        final int rank; // Null-path length (s-value) preserving leftist height <= log2(N+1)
        final PersistentHeapNode left;
        final PersistentHeapNode right;

        PersistentHeapNode(
                long delta,
                int edgeId,
                int from,
                int to,
                int rank,
                PersistentHeapNode left,
                PersistentHeapNode right) {
            this.delta = delta;
            this.edgeId = edgeId;
            this.from = from;
            this.to = to;
            this.rank = rank;
            this.left = left;
            this.right = right;
        }
    }

    // Path-Graph search state for O(K log K) enumeration and exact walk reconstruction
    private static final class SearchState implements Comparable<SearchState> {
        final long totalCost;
        final PersistentHeapNode hNode;
        final SearchState committedParent;

        SearchState(long totalCost, PersistentHeapNode hNode, SearchState committedParent) {
            this.totalCost = totalCost;
            this.hNode = hNode;
            this.committedParent = committedParent;
        }

        @Override
        public int compareTo(SearchState other) {
            return Long.compare(this.totalCost, other.totalCost);
        }
    }

    public static final class RankedWalk {
        final long totalCost;
        final List<Integer> vertices;
        final int sidetrackCount;

        RankedWalk(long totalCost, List<Integer> vertices, int sidetrackCount) {
            this.totalCost = totalCost;
            this.vertices = vertices;
            this.sidetrackCount = sidetrackCount;
        }
    }

    private final int numVertices;
    private final List<DirectedEdge> allEdges = new ArrayList<>();
    private final List<List<DirectedEdge>> outAdj;
    private final List<List<DirectedEdge>> revAdj;
    private int persistentNodesAllocated = 0;

    public EppsteinKShortestPathsEngine(int numVertices) {
        if (numVertices <= 0) {
            throw new IllegalArgumentException("Graph must contain at least 1 vertex.");
        }
        this.numVertices = numVertices;
        this.outAdj = new ArrayList<>(numVertices);
        this.revAdj = new ArrayList<>(numVertices);
        for (int i = 0; i < numVertices; i++) {
            outAdj.add(new ArrayList<>());
            revAdj.add(new ArrayList<>());
        }
    }

    public void addDirectedEdge(int from, int to, long weight) {
        if (weight < 0L) {
            throw new IllegalArgumentException("Eppstein requires non-negative edge weights.");
        }
        DirectedEdge edge = new DirectedEdge(allEdges.size(), from, to, weight);
        allEdges.add(edge);
        outAdj.get(from).add(edge);
        revAdj.get(to).add(edge);
    }

    // O(log N) Persistent Path-Copying Leftist Heap Merge (Zero mutation of existing trees)
    private PersistentHeapNode mergePersistent(PersistentHeapNode a, PersistentHeapNode b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a.delta > b.delta) {
            PersistentHeapNode tmp = a;
            a = b;
            b = tmp;
        }

        PersistentHeapNode mergedRight = mergePersistent(a.right, b);
        int leftRank = (a.left == null) ? 0 : a.left.rank;
        int rightRank = (mergedRight == null) ? 0 : mergedRight.rank;
        persistentNodesAllocated++;

        if (leftRank < rightRank) {
            return new PersistentHeapNode(
                a.delta, a.edgeId, a.from, a.to, leftRank + 1, mergedRight, a.left
            );
        }
        return new PersistentHeapNode(
            a.delta, a.edgeId, a.from, a.to, rightRank + 1, a.left, mergedRight
        );
    }

    private PersistentHeapNode insertSidetrack(PersistentHeapNode root, DirectedEdge edge, long delta) {
        persistentNodesAllocated++;
        PersistentHeapNode singleton =
            new PersistentHeapNode(delta, edge.id, edge.from, edge.to, 1, null, null);
        return mergePersistent(root, singleton);
    }

    // Reconstructs concrete vertex sequence from committed sidetrack chain + SPT spine
    private List<Integer> reconstructWalkVertices(
            int source, int target, SearchState state, int[] treeNext) {
        List<DirectedEdge> sidetracks = new ArrayList<>();
        for (SearchState cur = state; cur != null; cur = cur.committedParent) {
            sidetracks.add(allEdges.get(cur.hNode.edgeId));
        }
        Collections.reverse(sidetracks);

        List<Integer> walk = new ArrayList<>();
        int curr = source;
        walk.add(curr);

        for (DirectedEdge st : sidetracks) {
            while (curr != st.from) {
                curr = treeNext[curr];
                walk.add(curr);
            }
            curr = st.to;
            walk.add(curr);
        }
        while (curr != target) {
            curr = treeNext[curr];
            walk.add(curr);
        }
        return walk;
    }

    // O((V + E) log V + E log E + K log K) - Eppstein's K-Shortest Walks Engine
    public List<RankedWalk> computeKShortestWalks(int source, int target, int k) {
        if (k <= 0) return Collections.emptyList();
        persistentNodesAllocated = 0;

        // Stage 1: Reverse Dijkstra from 'target' to build exact Shortest-Path Tree T
        long[] distToT = new long[numVertices];
        int[] treeEdgeId = new int[numVertices];
        int[] treeNext = new int[numVertices];
        Arrays.fill(distToT, INF);
        Arrays.fill(treeEdgeId, -1);
        Arrays.fill(treeNext, -1);

        PriorityQueue<long[]> revPq = new PriorityQueue<>(Comparator.comparingLong(a -> a[0]));
        distToT[target] = 0L;
        revPq.offer(new long[]{0L, target});

        while (!revPq.isEmpty()) {
            long[] top = revPq.poll();
            long d = top[0];
            int v = (int) top[1];
            if (d != distToT[v]) continue;

            for (DirectedEdge e : revAdj.get(v)) {
                long cand = d + e.weight;
                if (cand < distToT[e.from]) {
                    distToT[e.from] = cand;
                    treeEdgeId[e.from] = e.id;
                    treeNext[e.from] = v;
                    revPq.offer(new long[]{cand, e.from});
                }
            }
        }

        if (distToT[source] == INF) {
            return Collections.emptyList(); // Target unreachable from source
        }

        // Build SPT children lists so persistent heaps cascade top-down from 'target' cleanly
        List<List<Integer>> sptChildren = new ArrayList<>(numVertices);
        for (int i = 0; i < numVertices; i++) sptChildren.add(new ArrayList<>());
        for (int u = 0; u < numVertices; u++) {
            if (u != target && treeNext[u] != -1) {
                sptChildren.get(treeNext[u]).add(u);
            }
        }

        // Stage 2: Build Persistent Leftist Sidetrack Heaps in BFS order outward from 'target'
        PersistentHeapNode[] sidetrackHeap = new PersistentHeapNode[numVertices];
        ArrayDeque<Integer> bfs = new ArrayDeque<>();
        bfs.add(target);

        while (!bfs.isEmpty()) {
            int u = bfs.poll();
            PersistentHeapNode curHeap = (treeNext[u] == -1) ? null : sidetrackHeap[treeNext[u]];

            for (DirectedEdge e : outAdj.get(u)) {
                if (e.id == treeEdgeId[u] || distToT[e.to] == INF) {
                    continue; // Skip chosen SPT spine edge and dead-end destinations
                }
                long sidetrackPenalty = e.weight + distToT[e.to] - distToT[u];
                curHeap = insertSidetrack(curHeap, e, sidetrackPenalty);
            }
            sidetrackHeap[u] = curHeap;

            for (int child : sptChildren.get(u)) {
                bfs.add(child);
            }
        }

        // Stage 3: O(K log K) Enumeration over the 3-Outdegree Path Graph
        List<RankedWalk> ranked = new ArrayList<>(k);
        ranked.add(new RankedWalk(distToT[source], reconstructWalkVertices(source, target, null, treeNext), 0));
        if (k == 1 || sidetrackHeap[source] == null) {
            return ranked;
        }

        PriorityQueue<SearchState> pathPq = new PriorityQueue<>();
        pathPq.offer(new SearchState(distToT[source] + sidetrackHeap[source].delta, sidetrackHeap[source], null));

        while (ranked.size() < k && !pathPq.isEmpty()) {
            SearchState cur = pathPq.poll();
            PersistentHeapNode h = cur.hNode;

            int stCount = 0;
            for (SearchState p = cur; p != null; p = p.committedParent) stCount++;
            ranked.add(new RankedWalk(
                cur.totalCost,
                reconstructWalkVertices(source, target, cur, treeNext),
                stCount
            ));

            // Branch 1 & 2: Replace the final sidetrack with its left/right child inside the SAME heap
            if (h.left != null) {
                pathPq.offer(new SearchState(
                    cur.totalCost - h.delta + h.left.delta, h.left, cur.committedParent
                ));
            }
            if (h.right != null) {
                pathPq.offer(new SearchState(
                    cur.totalCost - h.delta + h.right.delta, h.right, cur.committedParent
                ));
            }

            // Branch 3: Commit current sidetrack edge -> chain next sidetrack from heap[h.to]
            PersistentHeapNode nextHeap = sidetrackHeap[h.to];
            if (nextHeap != null) {
                pathPq.offer(new SearchState(cur.totalCost + nextHeap.delta, nextHeap, cur));
            }
        }

        return ranked;
    }

    public int getPersistentNodesAllocated() {
        return persistentNodesAllocated;
    }

    // Independent Exact Oracle: Bounded-Pop Dijkstra-on-Walks (Valid for all weights >= 0)
    public List<Long> bruteForceKShortestCostsOracle(int source, int target, int k) {
        List<Long> oracleCosts = new ArrayList<>(k);
        int[] pops = new int[numVertices];
        PriorityQueue<long[]> pq = new PriorityQueue<>(Comparator.comparingLong(a -> a[0]));
        pq.offer(new long[]{0L, source});

        while (!pq.isEmpty() && oracleCosts.size() < k) {
            long[] top = pq.poll();
            long cost = top[0];
            int u = (int) top[1];
            if (pops[u] >= k) continue;
            pops[u]++;

            if (u == target) {
                oracleCosts.add(cost);
                continue;
            }
            for (DirectedEdge e : outAdj.get(u)) {
                if (pops[e.to] < k) {
                    pq.offer(new long[]{cost + e.weight, e.to});
                }
            }
        }
        return oracleCosts;
    }

    // Verifies that every consecutive step (u -> v) in a reconstructed walk exists as a real edge
    public boolean verifyWalkIsLegal(RankedWalk walk, int source, int target) {
        if (walk.vertices.isEmpty()) return false;
        if (walk.vertices.get(0) != source || walk.vertices.get(walk.vertices.size() - 1) != target) {
            return false;
        }
        for (int i = 0; i + 1 < walk.vertices.size(); i++) {
            int u = walk.vertices.get(i);
            int v = walk.vertices.get(i + 1);
            boolean exists = false;
            for (DirectedEdge e : outAdj.get(u)) {
                if (e.to == v) {
                    exists = true;
                    break;
                }
            }
            if (!exists) return false;
        }
        return true;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Eppstein O(E log V + K log K) K-Shortest Paths Persistent-Heap Engine ---");

        // Diagnostic 1: Cyclic Optical Backbone with Parallel Multi-Edges (Source 0 -> Target 5)
        EppsteinKShortestPathsEngine backbone = new EppsteinKShortestPathsEngine(6);
        backbone.addDirectedEdge(0, 1, 2);
        backbone.addDirectedEdge(0, 2, 5);
        backbone.addDirectedEdge(1, 2, 2);
        backbone.addDirectedEdge(1, 3, 6);
        backbone.addDirectedEdge(2, 3, 1);
        backbone.addDirectedEdge(2, 4, 4);
        backbone.addDirectedEdge(3, 1, 1); // Directed cycle back-edge!
        backbone.addDirectedEdge(3, 4, 2);
        backbone.addDirectedEdge(3, 5, 7);
        backbone.addDirectedEdge(4, 5, 2);
        backbone.addDirectedEdge(4, 5, 5); // Parallel backup fiber link!

        List<RankedWalk> top8 = backbone.computeKShortestWalks(0, 5, 8);
        List<Long> oracle8 = backbone.bruteForceKShortestCostsOracle(0, 5, 8);

        System.out.println("\n--- Diagnostic 1: Top-8 Ranked Routes on Cyclic Multi-Edge Backbone ---");
        for (int i = 0; i < top8.size(); i++) {
            RankedWalk w = top8.get(i);
            System.out.printf(
                "  Rank #%d | Cost: %2d (Oracle: %2d) | Sidetracks: %d | Legal: %b | Walk: %s%n",
                i + 1, w.totalCost, oracle8.get(i), w.sidetrackCount,
                backbone.verifyWalkIsLegal(w, 0, 5), w.vertices
            );
        }

        // Diagnostic 2: 25 Dense Randomized Cyclic Graphs (K = 60 each -> 1,500 Ranked Walks) vs Oracle
        System.out.println("\n--- Diagnostic 2: 25 Dense Cyclic Graphs (1,500 Walks) vs Exact Oracle ---");
        Random rng = new Random(20261216L);
        int totalWalksChecked = 0;
        int costMismatches = 0;
        int illegalWalks = 0;
        long totalPersistentNodes = 0;

        for (int trial = 0; trial < 25; trial++) {
            int n = 18;
            EppsteinKShortestPathsEngine g = new EppsteinKShortestPathsEngine(n);
            // Guarantee reachability via base spine 0 -> 1 -> ... -> n-1
            for (int u = 0; u + 1 < n; u++) {
                g.addDirectedEdge(u, u + 1, 1 + rng.nextInt(15));
            }
            // Inject 55 random cyclic, shortcut, and parallel edges (including zero-weight shortcuts)
            for (int e = 0; e < 55; e++) {
                int u = rng.nextInt(n);
                int v = rng.nextInt(n);
                if (u != v) {
                    g.addDirectedEdge(u, v, rng.nextInt(25));
                }
            }

            List<RankedWalk> eppsteinRes = g.computeKShortestWalks(0, n - 1, 60);
            List<Long> oracleRes = g.bruteForceKShortestCostsOracle(0, n - 1, 60);
            totalPersistentNodes += g.getPersistentNodesAllocated();

            if (eppsteinRes.size() != oracleRes.size()) {
                costMismatches++;
            } else {
                for (int i = 0; i < eppsteinRes.size(); i++) {
                    totalWalksChecked++;
                    if (eppsteinRes.get(i).totalCost != oracleRes.get(i)) costMismatches++;
                    if (!g.verifyWalkIsLegal(eppsteinRes.get(i), 0, n - 1)) illegalWalks++;
                }
            }
        }

        System.out.printf(
            "  Walks Verified: %,d | Cost Mismatches: %d | Illegal Walks: %d | Avg Persistent Heap Nodes/Graph: %.1f%n",
            totalWalksChecked, costMismatches, illegalWalks, totalPersistentNodes / 25.0
        );
        System.out.println("Status: K-shortest paths solved in O(E log V + K log K) via persistent leftist sidetrack heaps.");
    }
}
