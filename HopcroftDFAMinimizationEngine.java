import java.util.*;

public class HopcroftDFAMinimizationEngine {

    public static final class DFA {
        final int numStates;
        final int alphabetSize;
        final int startState;
        final int[][] trans;       // trans[state][sym] in [0 .. numStates - 1]
        final boolean[] accepting;

        public DFA(int numStates, int alphabetSize, int startState, int[][] trans, boolean[] accepting) {
            if (numStates <= 0 || alphabetSize <= 0 || startState < 0 || startState >= numStates) {
                throw new IllegalArgumentException("Invalid DFA dimensions or start state.");
            }
            this.numStates = numStates;
            this.alphabetSize = alphabetSize;
            this.startState = startState;
            this.trans = trans;
            this.accepting = accepting;
        }

        public boolean accepts(int[] word) {
            int cur = startState;
            for (int sym : word) {
                cur = trans[cur][sym];
            }
            return accepting[cur];
        }
    }

    public static final class MinimizationResult {
        final DFA minimalDfa;
        final int reachableStates;
        final int totalPartitionSplits;
        final int worklistPops;

        MinimizationResult(DFA minimalDfa, int reachableStates, int totalPartitionSplits, int worklistPops) {
            this.minimalDfa = minimalDfa;
            this.reachableStates = reachableStates;
            this.totalPartitionSplits = totalPartitionSplits;
            this.worklistPops = worklistPops;
        }
    }

    public static final class EquivalenceReport {
        final boolean equivalent;
        final int[] shortestCounterexample; // null iff L(D1) == L(D2)
        final int productStatesExplored;

        EquivalenceReport(boolean equivalent, int[] shortestCounterexample, int productStatesExplored) {
            this.equivalent = equivalent;
            this.shortestCounterexample = shortestCounterexample;
            this.productStatesExplored = productStatesExplored;
        }
    }

    // Stage 1 Helper: Trims unreachable dead states in O(N * |Sigma|), remapping startState -> 0
    private static DFA trimUnreachable(DFA dfa) {
        int n = dfa.numStates;
        int sigma = dfa.alphabetSize;
        int[] oldToNew = new int[n];
        Arrays.fill(oldToNew, -1);
        int[] order = new int[n];

        int head = 0, tail = 0;
        oldToNew[dfa.startState] = 0;
        order[tail++] = dfa.startState;

        while (head < tail) {
            int u = order[head++];
            for (int sym = 0; sym < sigma; sym++) {
                int v = dfa.trans[u][sym];
                if (oldToNew[v] == -1) {
                    oldToNew[v] = tail;
                    order[tail++] = v;
                }
            }
        }

        int r = tail;
        int[][] newTrans = new int[r][sigma];
        boolean[] newAcc = new boolean[r];
        for (int newU = 0; newU < r; newU++) {
            int oldU = order[newU];
            newAcc[newU] = dfa.accepting[oldU];
            for (int sym = 0; sym < sigma; sym++) {
                newTrans[newU][sym] = oldToNew[dfa.trans[oldU][sym]];
            }
        }
        return new DFA(r, sigma, 0, newTrans, newAcc);
    }

    // O(|Sigma| * N log N) - Hopcroft's Smaller-Half Partition-Refinement DFA Minimization
    public static MinimizationResult minimizeHopcroft(DFA rawDfa) {
        DFA dfa = trimUnreachable(rawDfa);
        int r = dfa.numStates;
        int sigma = dfa.alphabetSize;

        // Build reverse transition adjacency invAdj[target * sigma + sym]
        @SuppressWarnings("unchecked")
        List<Integer>[] invAdj = new ArrayList[r * sigma];
        for (int i = 0; i < r * sigma; i++) {
            invAdj[i] = new ArrayList<>();
        }
        for (int u = 0; u < r; u++) {
            for (int sym = 0; sym < sigma; sym++) {
                invAdj[dfa.trans[u][sym] * sigma + sym].add(u);
            }
        }

        // Partition initial reachable states into {Accepting} and {NonAccepting}
        List<Integer> accList = new ArrayList<>();
        List<Integer> nonAccList = new ArrayList<>();
        for (int u = 0; u < r; u++) {
            if (dfa.accepting[u]) accList.add(u);
            else nonAccList.add(u);
        }

        // Trivial 1-state language (accepts Sigma* or empty language)
        if (accList.isEmpty() || nonAccList.isEmpty()) {
            int[][] singleTrans = new int[1][sigma];
            boolean[] singleAcc = new boolean[]{!accList.isEmpty()};
            return new MinimizationResult(new DFA(1, sigma, 0, singleTrans, singleAcc), r, 0, 0);
        }

        List<List<Integer>> blocks = new ArrayList<>(r);
        int[] blockOf = new int[r];
        int[] idxInBlock = new int[r];

        blocks.add(accList);
        for (int i = 0; i < accList.size(); i++) {
            int u = accList.get(i);
            blockOf[u] = 0;
            idxInBlock[u] = i;
        }
        blocks.add(nonAccList);
        for (int i = 0; i < nonAccList.size(); i++) {
            int u = nonAccList.get(i);
            blockOf[u] = 1;
            idxInBlock[u] = i;
        }

        boolean[] inWorklist = new boolean[r];
        ArrayDeque<Integer> worklist = new ArrayDeque<>();
        // Seed worklist strictly with the smaller of {Accepting, NonAccepting}
        int initialSeed = (accList.size() <= nonAccList.size()) ? 0 : 1;
        worklist.add(initialSeed);
        inWorklist[initialSeed] = true;

        // Reusable epoch-stamped split accumulators (zero per-iteration O(R) array allocations!)
        @SuppressWarnings("unchecked")
        List<Integer>[] splitIn = new ArrayList[r];
        int[] touchedEpoch = new int[r];
        int[] touchedList = new int[r];
        int splitEpoch = 0;

        int totalSplits = 0;
        int worklistPops = 0;

        while (!worklist.isEmpty()) {
            int splitterBlockId = worklist.poll();
            inWorklist[splitterBlockId] = false;
            worklistPops++;

            // Snapshot exact splitter members BEFORE looping over all symbols (guarantees exactness if A splits itself!)
            List<Integer> liveSplitter = blocks.get(splitterBlockId);
            int splitterLen = liveSplitter.size();
            int[] splitterSnap = new int[splitterLen];
            for (int i = 0; i < splitterLen; i++) {
                splitterSnap[i] = liveSplitter.get(i);
            }

            for (int sym = 0; sym < sigma; sym++) {
                splitEpoch++;
                int touchedCount = 0;

                // Gather predecessors X = delta^-1(A, sym), grouped directly by their current block ID
                for (int i = 0; i < splitterLen; i++) {
                    int target = splitterSnap[i];
                    List<Integer> preds = invAdj[target * sigma + sym];
                    for (int j = 0; j < preds.size(); j++) {
                        int u = preds.get(j);
                        int b = blockOf[u];
                        if (touchedEpoch[b] != splitEpoch) {
                            touchedEpoch[b] = splitEpoch;
                            touchedList[touchedCount++] = b;
                            if (splitIn[b] == null) {
                                splitIn[b] = new ArrayList<>();
                            } else {
                                splitIn[b].clear();
                            }
                        }
                        splitIn[b].add(u);
                    }
                }

                // Refine every block b that strictly intersects X (0 < |Y intersect X| < |Y|)
                for (int t = 0; t < touchedCount; t++) {
                    int b = touchedList[t];
                    List<Integer> bMembers = blocks.get(b);
                    List<Integer> moving = splitIn[b];

                    if (moving.size() == bMembers.size()) {
                        continue; // Entire block routes into A -> no split
                    }

                    int newBlockId = blocks.size();
                    List<Integer> newMembers = new ArrayList<>(moving.size());

                    // O(|moving|) Swap-with-Last removal from bMembers -> strictly preserves O(|Sigma| N log N)!
                    for (int k = 0; k < moving.size(); k++) {
                        int u = moving.get(k);
                        int pos = idxInBlock[u];
                        int lastPos = bMembers.size() - 1;
                        int lastElem = bMembers.get(lastPos);

                        bMembers.set(pos, lastElem);
                        idxInBlock[lastElem] = pos;
                        bMembers.remove(lastPos);

                        idxInBlock[u] = newMembers.size();
                        newMembers.add(u);
                        blockOf[u] = newBlockId;
                    }
                    blocks.add(newMembers);
                    totalSplits++;

                    // Hopcroft Smaller-Half Worklist Charging Rule
                    if (inWorklist[b]) {
                        worklist.add(newBlockId);
                        inWorklist[newBlockId] = true;
                    } else if (newMembers.size() <= bMembers.size()) {
                        worklist.add(newBlockId);
                        inWorklist[newBlockId] = true;
                    } else {
                        worklist.add(b);
                        inWorklist[b] = true;
                    }
                }
            }
        }

        // Canonical BFS Quotient Ordering so start state is 0 and state layout is unique up to isomorphism
        int numBlocks = blocks.size();
        int[] blockToCanon = new int[numBlocks];
        Arrays.fill(blockToCanon, -1);
        int[] canonToBlock = new int[numBlocks];

        int startBlock = blockOf[0];
        int qHead = 0, qTail = 0;
        blockToCanon[startBlock] = 0;
        canonToBlock[qTail++] = startBlock;

        while (qHead < qTail) {
            int blk = canonToBlock[qHead++];
            int rep = blocks.get(blk).get(0);
            for (int sym = 0; sym < sigma; sym++) {
                int dstBlk = blockOf[dfa.trans[rep][sym]];
                if (blockToCanon[dstBlk] == -1) {
                    blockToCanon[dstBlk] = qTail;
                    canonToBlock[qTail++] = dstBlk;
                }
            }
        }

        int minN = qTail;
        int[][] minTrans = new int[minN][sigma];
        boolean[] minAcc = new boolean[minN];
        for (int c = 0; c < minN; c++) {
            int rep = blocks.get(canonToBlock[c]).get(0);
            minAcc[c] = dfa.accepting[rep];
            for (int sym = 0; sym < sigma; sym++) {
                minTrans[c][sym] = blockToCanon[blockOf[dfa.trans[rep][sym]]];
            }
        }

        return new MinimizationResult(new DFA(minN, sigma, 0, minTrans, minAcc), r, totalSplits, worklistPops);
    }

    // O(N1 * N2 * |Sigma|) Exact Product-Automaton Language Equivalence & Shortest Distinguishing Witness Finder
    public static EquivalenceReport checkLanguageEquivalence(DFA d1, DFA d2) {
        if (d1.alphabetSize != d2.alphabetSize) {
            throw new IllegalArgumentException("DFAs must share identical alphabet size.");
        }
        int n1 = d1.numStates;
        int n2 = d2.numStates;
        int sigma = d1.alphabetSize;
        int totalPairs = n1 * n2;

        boolean[] visited = new boolean[totalPairs];
        int[] parentPair = new int[totalPairs];
        int[] parentSym = new int[totalPairs];
        int[] queue = new int[totalPairs];

        int startPair = d1.startState * n2 + d2.startState;
        visited[startPair] = true;
        parentPair[startPair] = -1;
        parentSym[startPair] = -1;

        int head = 0, tail = 0;
        queue[tail++] = startPair;

        while (head < tail) {
            int pair = queue[head++];
            int q1 = pair / n2;
            int q2 = pair % n2;

            if (d1.accepting[q1] != d2.accepting[q2]) {
                // Reconstruct shortest distinguishing witness string!
                List<Integer> revWord = new ArrayList<>();
                for (int cur = pair; parentPair[cur] != -1; cur = parentPair[cur]) {
                    revWord.add(parentSym[cur]);
                }
                int[] witness = new int[revWord.size()];
                for (int i = 0; i < witness.length; i++) {
                    witness[i] = revWord.get(witness.length - 1 - i);
                }
                return new EquivalenceReport(false, witness, head);
            }

            for (int sym = 0; sym < sigma; sym++) {
                int nxt = d1.trans[q1][sym] * n2 + d2.trans[q2][sym];
                if (!visited[nxt]) {
                    visited[nxt] = true;
                    parentPair[nxt] = pair;
                    parentSym[nxt] = sym;
                    queue[tail++] = nxt;
                }
            }
        }
        return new EquivalenceReport(true, null, head);
    }

    // Independent O(|Sigma| * N^2) Moore Table-Filling Oracle returning exact Myhill-Nerode minimal state count
    public static int mooreTableFillingMinStatesOracle(DFA rawDfa) {
        DFA dfa = trimUnreachable(rawDfa);
        int r = dfa.numStates;
        int sigma = dfa.alphabetSize;
        boolean[][] dist = new boolean[r][r];

        for (int i = 0; i < r; i++) {
            for (int j = i + 1; j < r; j++) {
                if (dfa.accepting[i] != dfa.accepting[j]) {
                    dist[i][j] = true;
                    dist[j][i] = true;
                }
            }
        }

        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < r; i++) {
                for (int j = i + 1; j < r; j++) {
                    if (dist[i][j]) continue;
                    for (int sym = 0; sym < sigma; sym++) {
                        int ni = dfa.trans[i][sym];
                        int nj = dfa.trans[j][sym];
                        if (dist[ni][nj]) {
                            dist[i][j] = true;
                            dist[j][i] = true;
                            changed = true;
                            break;
                        }
                    }
                }
            }
        }

        // Count equivalence classes (connected components of indistinguishable pairs)
        boolean[] seen = new boolean[r];
        int classes = 0;
        for (int i = 0; i < r; i++) {
            if (!seen[i]) {
                classes++;
                for (int j = i; j < r; j++) {
                    if (!dist[i][j]) seen[j] = true;
                }
            }
        }
        return classes;
    }

    // Builds an intentionally bloated DFA accepting binary numbers divisible by 'mod' using (mod * blowup) states!
    private static DFA buildBloatedBinaryDivisibilityDfa(int mod, int blowupFactor, int unreachableJunk, Random rng) {
        int active = mod * blowupFactor;
        int total = active + unreachableJunk;
        int[][] trans = new int[total][2];
        boolean[] acc = new boolean[total];

        for (int s = 0; s < active; s++) {
            int rem = s % mod;
            acc[s] = (rem == 0);
            for (int bit = 0; bit < 2; bit++) {
                int nextRem = (rem * 2 + bit) % mod;
                int randomCopy = rng.nextInt(blowupFactor);
                trans[s][bit] = randomCopy * mod + nextRem;
            }
        }
        // Inject unreachable dead-state islands that must be stripped cleanly
        for (int s = active; s < total; s++) {
            acc[s] = rng.nextBoolean();
            trans[s][0] = active + rng.nextInt(unreachableJunk);
            trans[s][1] = active + rng.nextInt(unreachableJunk);
        }
        return new DFA(total, 2, 0, trans, acc);
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Hopcroft O(|Sigma| N log N) DFA Minimization & Equivalence Prover ---");
        Random rng = new Random(20270101L);

        // Diagnostic 1: Bloated 5,020-State Binary Divisibility-by-7 DFA -> Exact 7-State Canonical Collapse!
        DFA bloatedDiv7 = buildBloatedBinaryDivisibilityDfa(7, 700, 120, rng);
        long t0 = System.nanoTime();
        MinimizationResult resDiv7 = minimizeHopcroft(bloatedDiv7);
        double div7Ms = (System.nanoTime() - t0) / 1_000_000.0;

        EquivalenceReport eqDiv7 = checkLanguageEquivalence(bloatedDiv7, resDiv7.minimalDfa);
        MinimizationResult idempotentCheck = minimizeHopcroft(resDiv7.minimalDfa);

        // Also mutate 1 accepting bit on the minimal DFA to verify shortest counterexample witness extraction!
        boolean[] brokenAcc = Arrays.copyOf(resDiv7.minimalDfa.accepting, resDiv7.minimalDfa.numStates);
        brokenAcc[3] = !brokenAcc[3];
        DFA brokenDiv7 = new DFA(resDiv7.minimalDfa.numStates, 2, 0, resDiv7.minimalDfa.trans, brokenAcc);
        EquivalenceReport diffReport = checkLanguageEquivalence(resDiv7.minimalDfa, brokenDiv7);

        System.out.println("\n--- Diagnostic 1: 5,020-State Bloated Div-by-7 Automaton -> Exact Myhill-Nerode Collapse ---");
        System.out.printf(
            "  Raw States: %,d (Reachable: %,d) -> Minimal States: %d (Expected: 7) in %.2f ms%n",
            bloatedDiv7.numStates, resDiv7.reachableStates, resDiv7.minimalDfa.numStates, div7Ms
        );
        System.out.printf(
            "  Hopcroft Telemetry : Splits=%d | Worklist Pops=%d | Idempotent Re-Minimize? %b%n",
            resDiv7.totalPartitionSplits, resDiv7.worklistPops,
            idempotentCheck.minimalDfa.numStates == resDiv7.minimalDfa.numStates
        );
        System.out.printf("  Product-Automaton L(Raw) == L(Min)?
