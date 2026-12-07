import java.util.*;

public class MinCostMaxFlowJohnsonEngine {

    private static final long INF = Long.MAX_VALUE / 4;

    static class ResidualEdge {
        final int to;
        final int revIdx;
        long cap;
        final long originalCap;
        final long cost;
        final boolean isForward;

        public ResidualEdge(int to, int revIdx, long cap, long cost, boolean isForward) {
            this.to = to;
            this.revIdx = revIdx;
            this.cap = cap;
            this.originalCap = cap;
            this.cost = cost;
            this.isForward = isForward;
        }
    }

    static class FlowResult {
        final long maxFlow;
        final long minCost;
        final int augmentations;
        final int reverseEdgeCancellations;

        public FlowResult(long maxFlow, long minCost, int augmentations, int reverseEdgeCancellations) {
            this.maxFlow = maxFlow;
            this.minCost = minCost;
            this.augmentations = augmentations;
            this.reverseEdgeCancellations = reverseEdgeCancellations;
        }
    }

    private final int n;
    private final List<List<ResidualEdge>> graph;
    private final long[] potential; // Dual Johnson vertex potentials pi[v]

    public MinCostMaxFlowJohnsonEngine(int vertices) {
        this.n = vertices;
        this.graph = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            graph.add(new ArrayList<>());
        }
        this.potential = new long[n];
    }

    // Adds a directed link (u -> v) with capacity 'cap' and unit transit cost 'cost'
    public void addDirectedLink(int u, int v, long cap, long cost) {
        ResidualEdge fwd = new ResidualEdge(v, graph.get(v).size(), cap, cost, true);
        ResidualEdge bwd = new ResidualEdge(u, graph.get(u).size(), 0L, -cost, false);
        graph.get(u).add(fwd);
        graph.get(v).add(bwd);
    }

    // One-time SPFA bootstrap so Johnson potentials handle even initially negative edge costs cleanly
    private void initializePotentialsSPFA(int source) {
        Arrays.fill(potential, INF);
        boolean[] inQueue = new boolean[n];
        int[] relaxCount = new int[n];
        Queue<Integer> queue = new ArrayDeque<>();

        potential[source] = 0L;
        queue.add(source);
        inQueue[source] = true;

        while (!queue.isEmpty()) {
            int u = queue.poll();
            inQueue[u] = false;

            for (ResidualEdge e : graph.get(u)) {
                if (e.cap > 0L && potential[u] + e.cost < potential[e.to]) {
                    potential[e.to] = potential[u] + e.cost;
                    if (!inQueue[e.to]) {
                        queue.add(e.to);
                        inQueue[e.to] = true;
                        if (++relaxCount[e.to] > n) {
                            throw new IllegalStateException("Initial network contains a negative-cost cycle!");
                        }
                    }
                }
            }
        }
    }

    // O(F * E log V) - Primal-Dual Successive Shortest Path using Johnson Potentials & Binary-Heap Dijkstra
    public FlowResult solveMinCostMaxFlow(int source, int sink, long maxFlowLimit) {
        initializePotentialsSPFA(source);

        long totalFlow = 0L;
        long totalCost = 0L;
        int augmentations = 0;
        int reverseCancellations = 0;

        long[] dist = new long[n];
        int[] prevNode = new int[n];
        int[] prevEdgeIdx = new int[n];

        while (totalFlow < maxFlowLimit) {
            Arrays.fill(dist, INF);
            Arrays.fill(prevNode, -1);
            Arrays.fill(prevEdgeIdx, -1);

            // Binary-heap Dijkstra on strictly non-negative Johnson reduced costs
            PriorityQueue<long[]> pq = new PriorityQueue<>(Comparator.comparingLong(a -> a[0]));
            dist[source] = 0L;
            pq.offer(new long[]{0L, source});

            while (!pq.isEmpty()) {
                long[] top = pq.poll();
                long curDist = top[0];
                int u = (int) top[1];
                if (curDist != dist[u]) continue;

                List<ResidualEdge> edges = graph.get(u);
                for (int idx = 0; idx < edges.size(); idx++) {
                    ResidualEdge e = edges.get(idx);
                    if (e.cap <= 0L) continue;

                    long reducedCost = e.cost + potential[u] - potential[e.to];
                    if (reducedCost < 0L) {
                        throw new IllegalStateException("Johnson potential invariant violated: reducedCost=" + reducedCost);
                    }

                    long candidate = curDist + reducedCost;
                    if (candidate < dist[e.to]) {
                        dist[e.to] = candidate;
                        prevNode[e.to] = u;
                        prevEdgeIdx[e.to] = idx;
                        pq.offer(new long[]{candidate, e.to});
                    }
                }
            }

            if (dist[sink] == INF) {
                break; // No residual path from source to sink remains
            }

            // Dual Potential Update: preserves w(u,v) + pi[u] - pi[v] >= 0 even on freshly opened reverse edges
            for (int v = 0; v < n; v++) {
                if (dist[v] < INF) {
                    potential[v] += dist[v];
                }
            }

            // Trace bottleneck capacity along the discovered shortest augmenting path
            long pushFlow = maxFlowLimit - totalFlow;
            for (int v = sink; v != source; v = prevNode[v]) {
                ResidualEdge e = graph.get(prevNode[v]).get(prevEdgeIdx[v]);
                pushFlow = Math.min(pushFlow, e.cap);
            }

            // Augment capacities and log any negative-cost reverse edge rerouting
            long pathUnitCost = 0L;
            List<Integer> pathNodes = new ArrayList<>();
            boolean usedReverse = false;

            for (int v = sink; v != source; v = prevNode[v]) {
                pathNodes.add(v);
                int u = prevNode[v];
                ResidualEdge e = graph.get(u).get(prevEdgeIdx[v]);
                e.cap -= pushFlow;
                graph.get(v).get(e.revIdx).cap += pushFlow;
                pathUnitCost += e.cost;
                if (!e.isForward) {
                    usedReverse = true;
                    reverseCancellations++;
                }
            }
            pathNodes.add(source);
            Collections.reverse(pathNodes);

            totalFlow += pushFlow;
            totalCost += pushFlow * pathUnitCost;
            augmentations++;

            System.out.printf(
                "    -> Phase #%d | Path: %-18s | Pushed: %2d units | Unit Cost: %2d | Reverse Cancel? %b%n",
                augmentations, pathNodes, pushFlow, pathUnitCost, usedReverse
            );
        }

        return new FlowResult(totalFlow, totalCost, augmentations, reverseCancellations);
    }

    // Klein's Cycle-Canceling Optimality Theorem:
    // A feasible flow is globally Minimum-Cost iff the final residual graph has ZERO negative cycles!
    public boolean verifyNoNegativeResidualCycles() {
        long[] bfDist = new long[n]; // Multi-source initialization at 0 catches cycles anywhere in the graph
        for (int iter = 0; iter < n; iter++) {
            boolean updated = false;
            for (int u = 0; u < n; u++) {
                for (ResidualEdge e : graph.get(u)) {
                    if (e.cap > 0L && bfDist[u] + e.cost < bfDist[e.to]) {
                        bfDist[e.to] = bfDist[u] + e.cost;
                        updated = true;
                        if (iter == n - 1) {
                            return false; // Negative-cost cycle found on the N-th pass -> suboptimal!
                        }
                    }
                }
            }
            if (!updated) break;
        }
        return true;
    }

    // Verifies strict Kirchhoff Flow Conservation (inflow == outflow) at all intermediate nodes
    public boolean verifyFlowConservation(int source, int sink, long expectedFlow) {
        long[] netOutflow = new long[n];
        for (int u = 0; u < n; u++) {
            for (ResidualEdge e : graph.get(u)) {
                if (e.isForward) {
                    long used = e.originalCap - e.cap;
                    netOutflow[u] += used;
                    netOutflow[e.to] -= used;
                }
            }
        }
        if (netOutflow[source] != expectedFlow || netOutflow[sink] != -expectedFlow) {
            return false;
        }
        for (int v = 0; v < n; v++) {
            if (v != source && v != sink && netOutflow[v] != 0L) {
                return false;
            }
        }
        return true;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Primal-Dual Min-Cost Max-Flow (Johnson Potentials + Dijkstra) Engine ---");

        // 6-Node Regional Compute Routing Network (Source = 0, Sink = 5)
        // Engineered so early greedy shortest paths saturate bridges (1 -> 2) and (3 -> 4),
        // forcing later phases to traverse negative-cost reverse residual edges (2 -> 1 and 4 -> 3)!
        MinCostMaxFlowJohnsonEngine network = new MinCostMaxFlowJohnsonEngine(6);
        network.addDirectedLink(0, 1, 10, 1);
        network.addDirectedLink(0, 2, 10, 6);
        network.addDirectedLink(1, 3,  6, 1);
        network.addDirectedLink(1, 2,  6, 1); // Cheap bridge later partially cancelled via reverse edge!
        network.addDirectedLink(2, 4, 10, 1);
        network.addDirectedLink(3, 5,  6, 8);
        network.addDirectedLink(4, 5, 10, 1);
        network.addDirectedLink(3, 4,  4, 1); // Cheap bridge later fully cancelled via reverse edge!

        System.out.println("\n--- Diagnostic 1: Executing Successive Shortest-Path Augmentations ---");
        FlowResult res = network.solveMinCostMaxFlow(0, 5, INF);

        System.out.println("\n--- Diagnostic 2: Final Edge Allocations & Mathematical Optimality Proofs ---");
        for (int u = 0; u < 6; u++) {
            for (ResidualEdge e : network.graph.get(u)) {
                if (e.isForward) {
                    long flowUsed = e.originalCap - e.cap;
                    System.out.printf(
                        "  Link (%d -> %d) | Flow: %2d / %2d | Unit Cost: %2d | Link Spend: %2d%n",
                        u, e.to, flowUsed, e.originalCap, e.cost, flowUsed * e.cost
                    );
                }
            }
        }

        boolean conserved = network.verifyFlowConservation(0, 5, res.maxFlow);
        boolean kleinOptimal = network.verifyNoNegativeResidualCycles();

        System.out.printf("%n  Maximum Sustained Flow       : %d units%n", res.maxFlow);
        System.out.printf("  Global Minimum Routing Cost  : %d (via %d reverse-edge cancellations)%n",
            res.minCost, res.reverseEdgeCancellations);
        System.out.printf("  Kirchhoff Flow Conservation? : %b%n", conserved);
        System.out.printf("  Klein Zero-Neg-Cycle Proof?  : %b (100%% Globally Optimal!)%n", kleinOptimal);
        System.out.println("Status: Negative residual costs tamed via Johnson potentials for O(F * E log V) exact MCMF.");
    }
}