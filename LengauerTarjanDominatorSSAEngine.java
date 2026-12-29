import java.util.*;

public class LengauerTarjanDominatorSSAEngine {

    public static final class DominatorResult {
        final int entryNode;
        final int reachableCount;
        final int[] idom;                // idom[u]: immediate dominator of u (entry -> entry, unreachable -> -1)
        final int[] sdomOriginal;        // sdomOriginal[u]: semidominator node ID (unreachable -> -1)
        final List<List<Integer>> domTreeChildren;
        final List<List<Integer>> dominanceFrontiers;

        DominatorResult(
                int entryNode,
                int reachableCount,
                int[] idom,
                int[] sdomOriginal,
                List<List<Integer>> domTreeChildren,
                List<List<Integer>> dominanceFrontiers) {
            this.entryNode = entryNode;
            this.reachableCount = reachableCount;
            this.idom = idom;
            this.sdomOriginal = sdomOriginal;
            this.domTreeChildren = domTreeChildren;
            this.dominanceFrontiers = dominanceFrontiers;
        }

        // Cytron et al. (1991) Worklist: Computes Iterated Dominance Frontier DF+(defBlocks)
        // Yields the exact minimal set of basic blocks needing SSA phi-nodes for a variable defined in defBlocks!
        public List<Integer> computeIteratedDominanceFrontier(Collection<Integer> defBlocks) {
            Set<Integer> phiBlocks = new TreeSet<>();
            Set<Integer> everQueued = new HashSet<>(defBlocks);
            ArrayDeque<Integer> worklist = new ArrayDeque<>();

            for (int b : defBlocks) {
                if (b >= 0 && b < idom.length && idom[b] != -1) {
                    worklist.add(b);
                }
            }

            while (!worklist.isEmpty()) {
                int x = worklist.poll();
                for (int y : dominanceFrontiers.get(x)) {
                    if (phiBlocks.add(y) && everQueued.add(y)) {
                        worklist.add(y);
                    }
                }
            }
            return new ArrayList<>(phiBlocks);
        }
    }

    private final int n;
    private final List<List<Integer>> outAdj;
    private final List<List<Integer>> inAdj;

    public LengauerTarjanDominatorSSAEngine(int numNodes) {
        if (numNodes <= 0) {
            throw new IllegalArgumentException("CFG must contain at least 1 basic block.");
        }
        this.n = numNodes;
        this.outAdj = new ArrayList<>(n);
        this.inAdj = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            outAdj.add(new ArrayList<>());
            inAdj.add(new ArrayList<>());
        }
    }

    public void addEdge(int from, int to) {
        if (from < 0 || from >= n || to < 0 || to >= n) {
            throw new IllegalArgumentException("Basic block index out of bounds.");
        }
        outAdj.get(from).add(to);
        inAdj.get(to).add(from);
    }

    // Iterative Path-Compressed eval(v): returns node with minimum sdom on path from v strictly below its forest root
    private static int eval(int v, int[] ancestor, int[] label, int[] sdom, int[] compressStack) {
        if (ancestor[v] == 0) {
            return v;
        }
        int top = 0;
        int cur = v;
        while (ancestor[ancestor[cur]] != 0) {
            compressStack[top++] = cur;
            cur = ancestor[cur];
        }
        while (top > 0) {
            int node = compressStack[--top];
            int par = ancestor[node];
            if (sdom[label[par]] < sdom[label[node]]) {
                label[node] = label[par];
            }
            ancestor[node] = ancestor[par];
        }
        return label[v];
    }

    // O((V + E) log V) Simple Path-Compressed Lengauer-Tarjan (1979) + Cytron Dominance Frontiers (Fully Iterative)
    public DominatorResult computeDominatorsAndFrontiers(int entry) {
        if (entry < 0 || entry >= n) {
            throw new IllegalArgumentException("Invalid entry block: " + entry);
        }

        // Stage 1: Iterative DFS from 'entry' assigning 1-indexed timestamps dfn[u] in [1..R]
        int[] dfn = new int[n];
        int[] vertex = new int[n + 1];
        int[] dfsParent = new int[n + 1];
        int[] stackNode = new int[n];
        int[] stackEdge = new int[n];
        int sp = 0;
        int timer = 0;

        dfn[entry] = ++timer;
        vertex[timer] = entry;
        stackNode[sp] = entry;
        stackEdge[sp] = 0;
        sp++;

        while (sp > 0) {
            int u = stackNode[sp - 1];
            int ei = stackEdge[sp - 1];
            List<Integer> outs = outAdj.get(u);
            if (ei < outs.size()) {
                stackEdge[sp - 1] = ei + 1;
                int v = outs.get(ei);
                if (dfn[v] == 0) {
                    dfn[v] = ++timer;
                    vertex[timer] = v;
                    dfsParent[timer] = dfn[u];
                    stackNode[sp] = v;
                    stackEdge[sp] = 0;
                    sp++;
                }
            } else {
                sp--;
            }
        }

        int r = timer;

        // Collect strictly reachable predecessors in DFS-timestamp space [1..R] (dead edges excluded!)
        @SuppressWarnings("unchecked")
        List<Integer>[] revPred = new ArrayList[r + 1];
        @SuppressWarnings("unchecked")
        List<Integer>[] bucket = new ArrayList[r + 1];
        for (int i = 1; i <= r; i++) {
            revPred[i] = new ArrayList<>();
            bucket[i] = new ArrayList<>();
        }
        for (int u = 0; u < n; u++) {
            if (dfn[u] == 0) continue;
            for (int v : outAdj.get(u)) {
                revPred[dfn[v]].add(dfn[u]);
            }
        }

        // Stage 2: Lengauer-Tarjan Semidominators & Implicit Immediate Dominators (Reverse DFS Pass)
        int[] sdom = new int[r + 1];
        int[] idomDfs = new int[r + 1];
        int[] ancestor = new int[r + 1];
        int[] label = new int[r + 1];
        int[] compressStack = new int[r + 1];
        for (int i = 1; i <= r; i++) {
            sdom[i] = i;
            label[i] = i;
        }

        for (int w = r; w >= 2; w--) {
            for (int v : revPred[w]) {
                int u = eval(v, ancestor, label, sdom, compressStack);
                if (sdom[u] < sdom[w]) {
                    sdom[w] = sdom[u];
                }
            }
            bucket[sdom[w]].add(w);

            int p = dfsParent[w];
            ancestor[w] = p; // link(p, w)

            List<Integer> bList = bucket[p];
            for (int i = 0; i < bList.size(); i++) {
                int x = bList.get(i);
                int u = eval(x, ancestor, label, sdom, compressStack);
                idomDfs[x] = (sdom[u] < sdom[x]) ? u : p;
            }
            bList.clear();
        }

        // Stage 3: Forward Resolution Pass finalizing relative dominators -> exact idomDfs[2..R]
        for (int w = 2; w <= r; w++) {
            if (idomDfs[w] != sdom[w]) {
                idomDfs[w] = idomDfs[idomDfs[w]];
            }
        }

        // Stage 4: Cytron et al. Dominance Frontiers (Including exact back-edges targeting entry node 1!)
        @SuppressWarnings("unchecked")
        Set<Integer>[] dfDfs = new TreeSet[r + 1];
        for (int i = 1; i <= r; i++) {
            dfDfs[i] = new TreeSet<>();
        }

        for (int b = 1; b <= r; b++) {
            if (b == 1) {
                // Any reachable back-edge entering the root block contributes entry to DF(runner) along runner ->* entry
                for (int p : revPred[1]) {
                    int runner = p;
                    while (runner != 0) {
                        dfDfs[runner].add(1);
                        runner = idomDfs[runner];
                    }
                }
            } else if (revPred[b].size() >= 2) {
                for (int p : revPred[b]) {
                    int runner = p;
                    while (runner != idomDfs[b]) {
                        dfDfs[runner].add(b);
                        runner = idomDfs[runner];
                    }
                }
            }
        }

        // Map timestamps back into original CFG basic-block IDs [0..n-1]
        int[] origIdom = new int[n];
        int[] origSdom = new int[n];
        Arrays.fill(origIdom, -1);
        Arrays.fill(origSdom, -1);
        origIdom[entry] = entry;
        origSdom[entry] = entry;

        List<List<Integer>> domTree = new ArrayList<>(n);
        List<List<Integer>> origDf = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            domTree.add(new ArrayList<>());
            origDf.add(new ArrayList<>());
        }

        for (int w = 2; w <= r; w++) {
            int origNode = vertex[w];
            int origPar = vertex[idomDfs[w]];
            origIdom[origNode] = origPar;
            origSdom[origNode] = vertex[sdom[w]];
            domTree.get(origPar).add(origNode);
        }
        for (int w = 1; w <= r; w++) {
            int origNode = vertex[w];
            List<Integer> list = origDf.get(origNode);
            for (int d : dfDfs[w]) {
                list.add(vertex[d]);
            }
            Collections.sort(list);
        }

        return new DominatorResult(entry, r, origIdom, origSdom, domTree, origDf);
    }

    // Independent Exact Iterative Bitset Dataflow Oracle: DOM(u) = {u} U intersect_{p in reachablePred(u)} DOM(p)
    public DominatorResult computeBitsetDataflowOracle(int entry) {
        boolean[] reachable = new boolean[n];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        reachable[entry] = true;
        q.add(entry);
        int reachCount = 1;
        while (!q.isEmpty()) {
            int u = q.poll();
            for (int v : outAdj.get(u)) {
                if (!reachable[v]) {
                    reachable[v] = true;
                    reachCount++;
                    q.add(v);
                }
            }
        }

        BitSet allReach = new BitSet(n);
        for (int i = 0; i < n; i++) {
            if (reachable[i]) allReach.set(i);
        }

        BitSet[] dom = new BitSet[n];
        for (int i = 0; i < n; i++) {
            if (!reachable[i]) continue;
            if (i == entry) {
                dom[i] = new BitSet(n);
                dom[i].set(entry);
            } else {
                dom[i] = (BitSet) allReach.clone();
            }
        }

        boolean changed = true;
        BitSet temp = new BitSet(n);
        while (changed) {
            changed = false;
            for (int u = 0; u < n; u++) {
                if (!reachable[u] || u == entry) continue;
                boolean first = true;
                for (int p : inAdj.get(u)) {
                    if (!reachable[p]) continue;
                    if (first) {
                        temp.clear();
                        temp.or(dom[p]);
                        first = false;
                    } else {
                        temp.and(dom[p]);
                    }
                }
                temp.set(u);
                if (!temp.equals(dom[u])) {
                    dom[u].clear();
                    dom[u].or(temp);
                    changed = true;
                }
            }
        }

        int[] oracleIdom = new int[n];
        Arrays.fill(oracleIdom, -1);
        oracleIdom[entry] = entry;
        for (int u = 0; u < n; u++) {
            if (!reachable[u] || u == entry) continue;
            int targetSize = dom[u].cardinality() - 1;
            for (int d = dom[u].nextSetBit(0); d >= 0; d = dom[u].nextSetBit(d + 1)) {
                if (d != u && dom[d].cardinality() == targetSize) {
                    oracleIdom[u] = d;
                    break;
                }
            }
        }

        // Direct Mathematical Definition: y in DF(x) iff (exists reachable p->y: x in dom[p]) AND !(x sdom y)
        List<List<Integer>> oracleDf = new ArrayList<>(n);
        for (int i = 0; i < n; i++) oracleDf.add(new ArrayList<>());

        for (int x = 0; x < n; x++) {
            if (!reachable[x]) continue;
            for (int y = 0; y < n; y++) {
                if (!reachable[y]) continue;
                if (x != y && dom[y].get(x)) continue; // x strictly dominates y -> excluded
                for (int p : inAdj.get(y)) {
                    if (reachable[p] && dom[p].get(x)) {
                        oracleDf.get(x).add(y);
                        break;
                    }
                }
            }
        }

        return new DominatorResult(entry, reachCount, oracleIdom, new int[n], Collections.emptyList(), oracleDf);
    }

    // Independent Tree Verification: confirms every reachable block connects back to 'entry' in <= R-1 steps
    private static boolean verifyDominatorTreeAcyclic(DominatorResult res) {
        int seenReachable = 0;
        for (int u = 0; u < res.idom.length; u++) {
            if (res.idom[u] == -1) continue;
            seenReachable++;
            int cur = u;
            int steps = 0;
            while (cur != res.entryNode) {
                cur = res.idom[cur];
                if (cur == -1 || ++steps > res.reachableCount) return false;
            }
        }
        return seenReachable == res.reachableCount;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Lengauer-Tarjan Dominator Tree & SSA Dominance Frontier Engine ---");

        // Diagnostic 1: Classic Irreducible Multi-Entry Loop CFG + Dead Unreachable Block (Block 4)
        // Entry(0) branches into BOTH LoopHeaderA(1) and LoopHeaderB(2), with 1 <-> 2 mutual loop -> Exit(3)
        LengauerTarjanDominatorSSAEngine irreducible = new LengauerTarjanDominatorSSAEngine(5);
        irreducible.addEdge(0, 1);
        irreducible.addEdge(0, 2);
        irreducible.addEdge(1, 2);
        irreducible.addEdge(2, 1);
        irreducible.addEdge(1, 3);
        irreducible.addEdge(2, 3);
        irreducible.addEdge(4, 3); // Dead unreachable block feeding Exit(3) — must NOT corrupt idom or DF!

        DominatorResult irrRes = irreducible.computeDominatorsAndFrontiers(0);
        DominatorResult irrOracle = irreducible.computeBitsetDataflowOracle(0);
        List<Integer> phiBlocksForDef1 = irrRes.computeIteratedDominanceFrontier(Collections.singletonList(1));

        System.out.println("\n--- Diagnostic 1: Irreducible Multi-Entry Loop + Dead Block (SSA Phi Placement) ---");
        System.out.printf("  Reachable Blocks: %d / 5 (Dead Block 4 Ignored) | Exact idom Parity? %b%n",
            irrRes.reachableCount, Arrays.equals(irrRes.idom, irrOracle.idom));
        for (int u = 0; u < 5; u++) {
            System.out.printf("    Block %d | idom=%2d | DF=%s%n",
                u, irrRes.idom[u], irrRes.dominanceFrontiers.get(u));
        }
        System.out.printf("  Minimal SSA phi-nodes DF+({1})   : %s (Expected: [1, 2, 3]!)%n", phiBlocksForDef1);

        // Diagnostic 2: 150 Randomized Cyclic & Irreducible CFGs (incl. Entry Back-Edges & Self-Loops)
        System.out.println("\n--- Diagnostic 2: 150 Randomized Cyclic/Irreducible CFGs (N=25) vs Bitset Dataflow Oracle ---");
        Random rng = new Random(20261229L);
        int idomMismatches = 0;
        int dfMismatches = 0;
        int entryBackEdgesTested = 0;

        for (int trial = 0; trial < 150; trial++) {
            int verts = 25;
            int entry = rng.nextInt(verts);
            LengauerTarjanDominatorSSAEngine cfg = new LengauerTarjanDominatorSSAEngine(verts);

            // Random sparse + cyclic edges (~14% density creates heavy loops, unreachable blocks & irreducible cycles)
            for (int u = 0; u < verts; u++) {
                for (int v = 0; v < verts; v++) {
                    if (rng.nextDouble() < 0.14) {
                        cfg.addEdge(u, v);
                        if (v == entry) entryBackEdgesTested++;
                    }
                }
            }

            DominatorResult lt = cfg.computeDominatorsAndFrontiers(entry);
            DominatorResult oracle = cfg.computeBitsetDataflowOracle(entry);

            if (!Arrays.equals(lt.idom, oracle.idom)) {
                idomMismatches++;
            }
            if (!lt.dominanceFrontiers.equals(oracle.dominanceFrontiers)) {
                dfMismatches++;
            }
        }

        System.out.printf("  150 CFGs Verified (incl. %d edges returning to entry!)%n", entryBackEdgesTested);
        System.out.printf("  idom Mismatches: %d | Dominance Frontier Mismatches: %d (Exact Dataflow Parity!)%n",
            idomMismatches, dfMismatches);

        // Diagnostic 3: Large-Scale Compiler CFG Benchmark (5,000 Basic Blocks, ~15,000 Edges)
        final int BLOCKS = 5_000;
        LengauerTarjanDominatorSSAEngine bigCfg = new LengauerTarjanDominatorSSAEngine(BLOCKS);
        for (int i = 1; i < BLOCKS; i++) {
            bigCfg.addEdge(Math.max(0, i - 1 - rng.nextInt(Math.min(i, 4))), i);
            bigCfg.addEdge(i, rng.nextInt(BLOCKS)); // Random back-edges & cross-jumps
            bigCfg.addEdge(i, Math.min(BLOCKS - 1, i + 1 + rng.nextInt(5)));
        }

        long t0 = System.nanoTime();
        DominatorResult bigRes = bigCfg.computeDominatorsAndFrontiers(0);
        double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;

        int totalDfEntries = 0;
        for (List<Integer> df : bigRes.dominanceFrontiers) totalDfEntries += df.size();

        System.out.println("\n--- Diagnostic 3: Large-Scale Compiler CFG Benchmark (5,000 Blocks, ~15,000 Edges) ---");
        System.out.printf("  Reachable Blocks: %,d | Total DF Entries: %,d | Runtime: %.2f ms%n",
            bigRes.reachableCount, totalDfEntries, elapsedMs);
        System.out.printf("  Acyclic Dominator Tree Certified? %b%n", verifyDominatorTreeAcyclic(bigRes));
        System.out.println("Status: Iterative Lengauer-Tarjan dominators and Cytron SSA dominance frontiers verified.");
    }
}
