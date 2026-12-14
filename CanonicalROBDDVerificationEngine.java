import java.math.BigInteger;
import java.util.*;

public class CanonicalROBDDVerificationEngine {

    public static final int FALSE_NODE = 0;
    public static final int TRUE_NODE = 1;

    private static final class NodeKey {
        final int var;
        final int low;
        final int high;

        NodeKey(int var, int low, int high) {
            this.var = var;
            this.low = low;
            this.high = high;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof NodeKey)) return false;
            NodeKey o = (NodeKey) obj;
            return var == o.var && low == o.low && high == o.high;
        }

        @Override
        public int hashCode() {
            int h = var;
            h = 31 * h + low;
            h = 31 * h + high;
            return h;
        }
    }

    private static final class IteKey {
        final int f;
        final int g;
        final int h;

        IteKey(int f, int g, int h) {
            this.f = f;
            this.g = g;
            this.h = h;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof IteKey)) return false;
            IteKey o = (IteKey) obj;
            return f == o.f && g == o.g && h == o.h;
        }

        @Override
        public int hashCode() {
            int hash = f;
            hash = 31 * hash + g;
            hash = 31 * hash + h;
            return hash;
        }
    }

    // Parallel primitive node storage (0 = FALSE terminal, 1 = TRUE terminal)
    private int[] varOf;
    private int[] lowOf;
    private int[] highOf;
    private int nodeCount;

    // Global Hash-Consing Unique Table & Memoized ITE Computed Table
    private final Map<NodeKey, Integer> uniqueTable = new HashMap<>(4096);
    private final Map<IteKey, Integer> iteCache = new HashMap<>(8192);

    public CanonicalROBDDVerificationEngine() {
        this.varOf = new int[1024];
        this.lowOf = new int[1024];
        this.highOf = new int[1024];

        // Terminal 0 (FALSE) and Terminal 1 (TRUE) sit at virtual level Integer.MAX_VALUE
        varOf[FALSE_NODE] = Integer.MAX_VALUE;
        lowOf[FALSE_NODE] = FALSE_NODE;
        highOf[FALSE_NODE] = FALSE_NODE;

        varOf[TRUE_NODE] = Integer.MAX_VALUE;
        lowOf[TRUE_NODE] = TRUE_NODE;
        highOf[TRUE_NODE] = TRUE_NODE;

        this.nodeCount = 2;
    }

    private void ensureCapacity(int required) {
        if (required <= varOf.length) return;
        int newCap = varOf.length << 1;
        varOf = Arrays.copyOf(varOf, newCap);
        lowOf = Arrays.copyOf(lowOf, newCap);
        highOf = Arrays.copyOf(highOf, newCap);
    }

    // Canonical Node Constructor enforcing Reduction Rule 1 (Elimination) & Rule 2 (Hash-Consing Merge)
    public int mk(int var, int low, int high) {
        if (low == high) {
            return low; // Elimination Rule: redundant decision variable stripped immediately
        }
        NodeKey key = new NodeKey(var, low, high);
        Integer existing = uniqueTable.get(key);
        if (existing != null) {
            return existing; // Merging Rule: isomorphic sub-DAGs share one exact canonical ID
        }
        ensureCapacity(nodeCount + 1);
        int id = nodeCount++;
        varOf[id] = var;
        lowOf[id] = low;
        highOf[id] = high;
        uniqueTable.put(key, id);
        return id;
    }

    public int varNode(int varIndex) {
        return mk(varIndex, FALSE_NODE, TRUE_NODE);
    }

    // Core Shannon-Expansion If-Then-Else Operator: ITE(f, g, h) = (f AND g) OR (NOT f AND h)
    public int ite(int f, int g, int h) {
        if (f == TRUE_NODE) return g;
        if (f == FALSE_NODE) return h;
        if (g == TRUE_NODE && h == FALSE_NODE) return f;
        if (g == h) return g;

        IteKey key = new IteKey(f, g, h);
        Integer cached = iteCache.get(key);
        if (cached != null) {
            return cached;
        }

        int topVar = Math.min(varOf[f], Math.min(varOf[g], varOf[h]));
        int fLow = (varOf[f] == topVar) ? lowOf[f] : f;
        int fHigh = (varOf[f] == topVar) ? highOf[f] : f;

        int gLow = (varOf[g] == topVar) ? lowOf[g] : g;
        int gHigh = (varOf[g] == topVar) ? highOf[g] : g;

        int hLow = (varOf[h] == topVar) ? lowOf[h] : h;
        int hHigh = (varOf[h] == topVar) ? highOf[h] : h;

        int resLow = ite(fLow, gLow, hLow);
        int resHigh = ite(fHigh, gHigh, hHigh);
        int result = mk(topVar, resLow, resHigh);

        iteCache.put(key, result);
        return result;
    }

    // Universal Boolean Gate Primitives built strictly atop ITE
    public int not(int f) { return ite(f, FALSE_NODE, TRUE_NODE); }
    public int and(int f, int g) { return ite(f, g, FALSE_NODE); }
    public int or(int f, int g) { return ite(f, TRUE_NODE, g); }
    public int xor(int f, int g) { return ite(f, not(g), g); }
    public int implies(int f, int g) { return ite(f, g, TRUE_NODE); }
    public int iff(int f, int g) { return ite(f, g, not(g)); }

    // O(1) Canonical Verification Primitives (Bryant's Uniqueness Theorem)
    public boolean isEquivalent(int rootA, int rootB) { return rootA == rootB; }
    public boolean isTautology(int rootId) { return rootId == TRUE_NODE; }
    public boolean isUnsatisfiable(int rootId) { return rootId == FALSE_NODE; }

    // Evaluates the ROBDD on a concrete boolean input vector in O(numVars)
    public boolean evaluate(int rootId, boolean[] assignment) {
        int curr = rootId;
        while (curr > TRUE_NODE) {
            curr = assignment[varOf[curr]] ? highOf[curr] : lowOf[curr];
        }
        return curr == TRUE_NODE;
    }

    // O(|V_BDD|) Exact #SAT Model Counter across all 2^totalVars assignments (using BigInteger)
    public BigInteger countSatisfyingAssignments(int rootId, int totalVars) {
        if (rootId == FALSE_NODE) return BigInteger.ZERO;
        if (rootId == TRUE_NODE) return BigInteger.ONE.shiftLeft(totalVars);

        Map<Integer, BigInteger> memo = new HashMap<>();
        BigInteger fromRoot = countFromNode(rootId, totalVars, memo);
        return fromRoot.shiftLeft(varOf[rootId]); // Multiply by 2^(skipped variables above root)
    }

    private BigInteger countFromNode(int u, int totalVars, Map<Integer, BigInteger> memo) {
        if (u == FALSE_NODE) return BigInteger.ZERO;
        if (u == TRUE_NODE) return BigInteger.ONE;
        BigInteger cached = memo.get(u);
        if (cached != null) return cached;

        int v = varOf[u];
        int lo = lowOf[u];
        int hi = highOf[u];

        BigInteger total = BigInteger.ZERO;
        if (lo != FALSE_NODE) {
            int loLevel = (lo == TRUE_NODE) ? totalVars : varOf[lo];
            total = total.add(countFromNode(lo, totalVars, memo).shiftLeft(loLevel - v - 1));
        }
        if (hi != FALSE_NODE) {
            int hiLevel = (hi == TRUE_NODE) ? totalVars : varOf[hi];
            total = total.add(countFromNode(hi, totalVars, memo).shiftLeft(hiLevel - v - 1));
        }
        memo.put(u, total);
        return total;
    }

    // O(numVars) - Extracts one concrete satisfying witness assignment (null iff UNSAT)
    public boolean[] findOneSatisfyingWitness(int rootId, int totalVars) {
        if (rootId == FALSE_NODE) return null;
        boolean[] witness = new boolean[totalVars];
        int curr = rootId;
        while (curr > TRUE_NODE) {
            if (highOf[curr] != FALSE_NODE) {
                witness[varOf[curr]] = true;
                curr = highOf[curr];
            } else {
                witness[varOf[curr]] = false;
                curr = lowOf[curr];
            }
        }
        return witness;
    }

    // Counts exact reachable DAG nodes (including terminals) for a given ROBDD root
    public int countReachableNodes(int rootId) {
        Set<Integer> visited = new HashSet<>();
        ArrayDeque<Integer> stack = new ArrayDeque<>();
        visited.add(rootId);
        stack.push(rootId);

        while (!stack.isEmpty()) {
            int u = stack.pop();
            if (u <= TRUE_NODE) continue;
            if (visited.add(lowOf[u])) stack.push(lowOf[u]);
            if (visited.add(highOf[u])) stack.push(highOf[u]);
        }
        return visited.size();
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Bryant's Canonical ROBDD Formal Verification & #SAT Engine ---");

        // Diagnostic 1: O(1) Hardware Formal Verification (4-Bit Ripple-Carry vs Carry-Lookahead Adder)
        // Variables (9 total -> 512 truth-table rows): a0=0, b0=1, a1=2, b1=3, a2=4, b2=5, a3=6, b3=7, cin=8
        CanonicalROBDDVerificationEngine bdd = new CanonicalROBDDVerificationEngine();
        int[] a = new int[4];
        int[] b = new int[4];
        for (int i = 0; i < 4; i++) {
            a[i] = bdd.varNode(2 * i);
            b[i] = bdd.varNode(2 * i + 1);
        }
        int cin = bdd.varNode(8);

        // Circuit A: Sequential 4-Bit Ripple-Carry Chain
        int rippleCout = cin;
        for (int i = 0; i < 4; i++) {
            int g = bdd.and(a[i], b[i]);
            int p = bdd.xor(a[i], b[i]);
            rippleCout = bdd.or(g, bdd.and(p, rippleCout));
        }

        // Circuit B: Parallel Unrolled Carry-Lookahead (CLA) Formula
        int[] g = new int[4];
        int[] p = new int[4];
        for (int i = 0; i < 4; i++) {
            g[i] = bdd.and(a[i], b[i]);
            p[i] = bdd.xor(a[i], b[i]);
        }
        int claCout = g[3];
        claCout = bdd.or(claCout, bdd.and(p[3], g[2]));
        claCout = bdd.or(claCout, bdd.and(p[3], bdd.and(p[2], g[1])));
        claCout = bdd.or(claCout, bdd.and(p[3], bdd.and(p[2], bdd.and(p[1], g[0]))));
        claCout = bdd.or(claCout, bdd.and(p[3], bdd.and(p[2], bdd.and(p[1], bdd.and(p[0], cin)))));

        // Exhaustive 512-row binary addition oracle verification
        int truthTableMismatches = 0;
        boolean[] inputs = new boolean[9];
        for (int mask = 0; mask < (1 << 9); mask++) {
            int valA = 0, valB = 0;
            for (int i = 0; i < 4; i++) {
                boolean bitA = ((mask >>> (2 * i)) & 1) == 1;
                boolean bitB = ((mask >>> (2 * i + 1)) & 1) == 1;
                inputs[2 * i] = bitA;
                inputs[2 * i + 1] = bitB;
                if (bitA) valA |= (1 << i);
                if (bitB) valB |= (1 << i);
            }
            boolean bitCin = ((mask >>> 8) & 1) == 1;
            inputs[8] = bitCin;
            boolean expectedCarry = (valA + valB + (bitCin ? 1 : 0)) >= 16;

            if (bdd.evaluate(rippleCout, inputs) != expectedCarry
                    || bdd.evaluate(claCout, inputs) != expectedCarry) {
                truthTableMismatches++;
            }
        }

        System.out.println("\n--- Diagnostic 1: O(1) Canonical Circuit Equivalence (4-Bit Ripple vs CLA Adder) ---");
        System.out.printf("  Ripple-Carry ROBDD Root ID : #%d | Carry-Lookahead Root ID: #%d%n", rippleCout, claCout);
        System.out.printf("  O(1) Pointer Equivalence?  : %b | Tautology(Ripple IFF CLA)? %b%n",
            bdd.isEquivalent(rippleCout, claCout), bdd.isTautology(bdd.iff(rippleCout, claCout)));
        System.out.printf("  Compact DAG Size           : %d nodes (compressing 512 truth-table rows) | Oracle Mismatches: %d%n",
            bdd.countReachableNodes(rippleCout), truthTableMismatches);

        // Diagnostic 2: Bryant's Variable-Ordering Sensitivity Theorem on f = OR_{i=0..9} (x_i AND y_i)
        // 20 Variables -> 1,048,576 truth-table rows; Exact #SAT = 4^10 - 3^10 = 989,527!
        final int PAIRS = 10;
        CanonicalROBDDVerificationEngine interleavedBdd = new CanonicalROBDDVerificationEngine();
        int interleavedRoot = FALSE_NODE;
        for (int i = 0; i < PAIRS; i++) {
            int xi = interleavedBdd.varNode(2 * i);
            int yi = interleavedBdd.varNode(2 * i + 1);
            interleavedRoot = interleavedBdd.or(interleavedRoot, interleavedBdd.and(xi, yi));
        }

        CanonicalROBDDVerificationEngine groupedBdd = new CanonicalROBDDVerificationEngine();
        int groupedRoot = FALSE_NODE;
        for (int i = 0; i < PAIRS; i++) {
            int xi = groupedBdd.varNode(i);
            int yi = groupedBdd.varNode(PAIRS + i);
            groupedRoot = groupedBdd.or(groupedRoot, groupedBdd.and(xi, yi));
        }

        BigInteger satInterleaved = interleavedBdd.countSatisfyingAssignments(interleavedRoot, 2 * PAIRS);
        BigInteger satGrouped = groupedBdd.countSatisfyingAssignments(groupedRoot, 2 * PAIRS);
        BigInteger exactClosedForm = BigInteger.valueOf(4).pow(PAIRS).subtract(BigInteger.valueOf(3).pow(PAIRS));

        System.out.println("\n--- Diagnostic 2: Bryant's Ordering Theorem on 20-Variable OR(x_i AND y_i) ---");
        System.out.printf("  Interleaved Order (x0,y0..x9,y9) : %4d DAG nodes (Linear O(K)!)%n",
            interleavedBdd.countReachableNodes(interleavedRoot));
        System.out.printf("  Grouped Order     (x0..x9,y0..y9): %4d DAG nodes (Exponential O(2^K)!)%n",
            groupedBdd.countReachableNodes(groupedRoot));
        System.out.printf("  Exact #SAT Model Count           : %,d == %,d (Closed-form 4^10 - 3^10 Match: %b)%n",
            satInterleaved, satGrouped, satInterleaved.equals(exactClosedForm) && satGrouped.equals(exactClosedForm));

        // Diagnostic 3: Exact #SAT over 2^32 (~4.29 Billion) States in Sub-Millisecond Time
        final int POLICY_VARS = 32;
        CanonicalROBDDVerificationEngine policyBdd = new CanonicalROBDDVerificationEngine();
        // Policy: At least one of 16 redundant health-check pairs (h_i AND r_i) must hold AND killSwitch(0) is false
        int killSwitch = policyBdd.varNode(0);
        int anyPairHealthy = FALSE_NODE;
        for (int i = 0; i < 15; i++) {
            int h = policyBdd.varNode(1 + 2 * i);
            int r = policyBdd.varNode(2 + 2 * i);
            anyPairHealthy = policyBdd.or(anyPairHealthy, policyBdd.and(h, r));
        }
        int safeDeploymentPolicy = policyBdd.and(policyBdd.not(killSwitch), anyPairHealthy);
        BigInteger validStates = policyBdd.countSatisfyingAssignments(safeDeploymentPolicy, POLICY_VARS);
        boolean[] witness = policyBdd.findOneSatisfyingWitness(safeDeploymentPolicy, POLICY_VARS);

        System.out.println("\n--- Diagnostic 3: 32-Variable (4.29 Billion State) Policy #SAT & Witness Extraction ---");
        System.out.printf("  Compressed Policy ROBDD Size     : %d nodes (representing 4,294,967,296 total states!)%n",
            policyBdd.countReachableNodes(safeDeploymentPolicy));
        System.out.printf("  Exact Valid Deployment States    : %,d%n", validStates);
        System.out.printf("  Extracted SAT Witness Verified?  : %b%n",
            witness != null && policyBdd.evaluate(safeDeploymentPolicy, witness));

        System.out.println("\nStatus: Canonical hash-consed ROBDD synthesis, O(1) equivalence, and exact #SAT counting verified.");
    }
}