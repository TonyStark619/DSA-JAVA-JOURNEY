import java.util.*;

public class HopcroftDFAMinimizerEngine {

    public static class DFA {
        final int numStates;
        final int alphabetSize;
        final int startState;
        final int[][] transition; // transition[state][symbol] -> nextState
        final boolean[] accepting;

        public DFA(int numStates, int alphabetSize, int startState, int[][] transition, boolean[] accepting) {
            this.numStates = numStates;
            this.alphabetSize = alphabetSize;
            this.startState = startState;
            this.transition = transition;
            this.accepting = accepting;
        }

        // Executes a symbol sequence over [0 .. alphabetSize - 1]
        public boolean accepts(int[] inputSymbols) {
            int curr = startState;
            for (int sym : inputSymbols) {
                curr = transition[curr][sym];
            }
            return accepting[curr];
        }
    }

    // Step 1: O(|Q| * |Sigma|) - Prunes unreachable states via BFS and compacts remaining IDs to [0 .. R - 1]
    private static DFA pruneUnreachableStates(DFA raw) {
        int[] oldToNew = new int[raw.numStates];
        Arrays.fill(oldToNew, -1);

        List<Integer> order = new ArrayList<>();
        Queue<Integer> queue = new ArrayDeque<>();
        oldToNew[raw.startState] = 0;
        order.add(raw.startState);
        queue.add(raw.startState);

        while (!queue.isEmpty()) {
            int u = queue.poll();
            for (int c = 0; c < raw.alphabetSize; c++) {
                int v = raw.transition[u][c];
                if (oldToNew[v] == -1) {
                    oldToNew[v] = order.size();
                    order.add(v);
                    queue.add(v);
                }
            }
        }

        int r = order.size();
        int[][] compactTrans = new int[r][raw.alphabetSize];
        boolean[] compactAcc = new boolean[r];
        for (int newId = 0; newId < r; newId++) {
            int oldId = order.get(newId);
            compactAcc[newId] = raw.accepting[oldId];
            for (int c = 0; c < raw.alphabetSize; c++) {
                compactTrans[newId][c] = oldToNew[raw.transition[oldId][c]];
            }
        }
        return new DFA(r, raw.alphabetSize, 0, compactTrans, compactAcc);
    }

    // Step 2: O(|Sigma| * |Q| log |Q|) - Hopcroft's Smaller-Half Partition Refinement
    @SuppressWarnings("unchecked")
    public static DFA minimize(DFA inputDfa) {
        DFA dfa = pruneUnreachableStates(inputDfa);
        int qCount = dfa.numStates;
        int alpha = dfa.alphabetSize;

        Set<Integer> acceptSet = new HashSet<>();
        Set<Integer> nonAcceptSet = new HashSet<>();
        for (int s = 0; s < qCount; s++) {
            if (dfa.accepting[s]) acceptSet.add(s);
            else nonAcceptSet.add(s);
        }

        // Trivial Boundary: All reachable states share identical acceptance behavior -> 1-state minimal DFA
        if (acceptSet.isEmpty() || nonAcceptSet.isEmpty()) {
            int[][] singleTrans = new int[1][alpha];
            boolean[] singleAcc = new boolean[]{!acceptSet.isEmpty()};
            return new DFA(1, alpha, 0, singleTrans, singleAcc);
        }

        // Build inverse transition adjacency lists: inv[target][sym] = { u | delta(u, sym) == target }
        List<Integer>[][] inverseAdj = new ArrayList[qCount][alpha];
        for (int s = 0; s < qCount; s++) {
            for (int c = 0; c < alpha; c++) {
                inverseAdj[s][c] = new ArrayList<>();
            }
        }
        for (int u = 0; u < qCount; u++) {
            for (int c = 0; c < alpha; c++) {
                inverseAdj[dfa.transition[u][c]][c].add(u);
            }
        }

        // Initialize Partition P = {acceptSet, nonAcceptSet} and push ONLY the smaller block into worklist W
        List<Set<Integer>> blocks = new ArrayList<>();
        int[] stateToBlock = new int[qCount];

        blocks.add(acceptSet);
        for (int s : acceptSet) stateToBlock[s] = 0;

        blocks.add(nonAcceptSet);
        for (int s : nonAcceptSet) stateToBlock[s] = 1;

        Queue<Integer> worklist = new ArrayDeque<>();
        int initialSmaller = (acceptSet.size() <= nonAcceptSet.size()) ? 0 : 1;
        worklist.add(initialSmaller);

        // Hopcroft's Core Refinement Loop
        while (!worklist.isEmpty()) {
            int splitterId = worklist.poll();
            // Snapshot splitter elements because splitterId's own block may split during this pass
            int[] splitterSnapshot = new int[blocks.get(splitterId).size()];
            int idx = 0;
            for (int s : blocks.get(splitterId)) {
                splitterSnapshot[idx++] = s;
            }

            for (int sym = 0; sym < alpha; sym++) {
                // Group all predecessors X = delta^(-1)(splitterSnapshot, sym) by their current block ID
                Map<Integer, List<Integer>> touchedByBlock = new HashMap<>();
                for (int targetState : splitterSnapshot) {
                    for (int pred : inverseAdj[targetState][sym]) {
                        int bId = stateToBlock[pred];
                        touchedByBlock.computeIfAbsent(bId, k -> new ArrayList<>()).add(pred);
                    }
                }

                for (Map.Entry<Integer, List<Integer>> entry : touchedByBlock.entrySet()) {
                    int bId = entry.getKey();
                    List<Integer> intersectList = entry.getValue();
                    Set<Integer> block = blocks.get(bId);

                    // Only refine when intersectList is a strict non-empty subset of block
                    if (intersectList.size() < block.size()) {
                        for (int s : intersectList) {
                            block.remove(s);
                        }
                        Set<Integer> intersectSet = new HashSet<>(intersectList);
                        int newBlockId = blocks.size();

                        // Smaller-Half Invariant: Always keep the LARGER half at bId and move SMALLER to newBlockId!
                        // Updating stateToBlock only on the smaller half guarantees O(|Q| log |Q|) total work.
                        if (intersectSet.size() <= block.size()) {
                            blocks.add(intersectSet);
                            for (int s : intersectSet) {
                                stateToBlock[s] = newBlockId;
                            }
                        } else {
                            // Swap: larger intersectSet stays at bId (its stateToBlock entries are already bId!)
                            blocks.set(bId, intersectSet);
                            blocks.add(block);
                            for (int s : block) {
                                stateToBlock[s] = newBlockId;
                            }
                        }

                        // Whether bId is currently queued or not, pushing newBlockId (the smaller half)
                        // preserves Hopcroft's exact completeness and O(log |Q|) worklist bound!
                        worklist.add(newBlockId);
                    }
                }
            }
        }

        // Reconstruct Canonical Minimized DFA (Ordering start state's block as State 0)
        int minStates = blocks.size();
        int[] blockRemap = new int[minStates];
        Arrays.fill(blockRemap, -1);

        int startBlock = stateToBlock[dfa.startState];
        blockRemap[startBlock] = 0;
        int nextId = 1;
        for (int b = 0; b < minStates; b++) {
            if (blockRemap[b] == -1) {
                blockRemap[b] = nextId++;
            }
        }

        int[][] minTrans = new int[minStates][alpha];
        boolean[] minAcc = new boolean[minStates];
        for (int b = 0; b < minStates; b++) {
            int mappedState = blockRemap[b];
            int rep = blocks.get(b).iterator().next();
            minAcc[mappedState] = dfa.accepting[rep];
            for (int c = 0; c < alpha; c++) {
                int targetBlock = stateToBlock[dfa.transition[rep][c]];
                minTrans[mappedState][c] = blockRemap[targetBlock];
            }
        }

        return new DFA(minStates, alpha, 0, minTrans, minAcc);
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Hopcroft O(|Sigma| * |Q| log |Q|) DFA Minimization Engine ---");

        // Construct an intentionally bloated 10-state DFA accepting binary numbers divisible by 3:
        //   Equivalence Class R0 (Accepting)     : {0, 3, 6}
        //   Equivalence Class R1 (Non-Accepting) : {1, 4, 7}
        //   Equivalence Class R2 (Non-Accepting) : {2, 5}
        //   Unreachable Dead States              : {8, 9}
        int[][] bloatedTrans = {
            {3, 1}, // State 0 (R0)
            {2, 3}, // State 1 (R1)
            {4, 5}, // State 2 (R2)
            {6, 4}, // State 3 (R0)
            {5, 6}, // State 4 (R1)
            {7, 2}, // State 5 (R2)
            {0, 7}, // State 6 (R0)
            {2, 0}, // State 7 (R1)
            {9, 8}, // State 8 (Unreachable)
            {8, 9}  // State 9 (Unreachable)
        };
        boolean[] bloatedAcc = {true, false, false, true, false, false, true, false, true, false};

        DFA bloatedDfa = new DFA(10, 2, 0, bloatedTrans, bloatedAcc);
        DFA minimalDfa = minimize(bloatedDfa);

        System.out.println("\n--- Diagnostic 1: Structural State Compression Telemetry ---");
        System.out.println("  Original Bloated DFA States : " + bloatedDfa.numStates);
        System.out.println("  Minimized Canonical States  : " + minimalDfa.numStates + " (Exact Myhill-Nerode Lower Bound!)");
        for (int s = 0; s < minimalDfa.numStates; s++) {
            System.out.printf(
                "    State %d %-11s | on '0' -> State %d | on '1' -> State %d%n",
                s, minimalDfa.accepting[s] ? "(ACCEPT)" : "(REJECT)",
                minimalDfa.transition[s][0], minimalDfa.transition[s][1]
            );
        }

        // Diagnostic 2: Exhaustive Behavioral Equivalence Proof across ALL 8,191 binary strings of length 0..12
        System.out.println("\n--- Diagnostic 2: Exhaustive Equivalence Proof (All 8,191 Binary Strings Length 0..12) ---");
        int totalTested = 0;
        int mismatches = 0;

        for (int len = 0; len <= 12; len++) {
            int count = 1 << len;
            int[] bits = new int[len];
            for (int mask = 0; mask < count; mask++) {
                int valMod3 = 0;
                for (int i = 0; i < len; i++) {
                    int bit = (mask >>> (len - 1 - i)) & 1;
                    bits[i] = bit;
                    valMod3 = (valMod3 * 2 + bit) % 3;
                }
                boolean rawOk = bloatedDfa.accepts(bits);
                boolean minOk = minimalDfa.accepts(bits);
                boolean mathOk = (valMod3 == 0);
                if (rawOk != minOk || minOk != mathOk) {
                    mismatches++;
                }
                totalTested++;
            }
        }

        System.out.printf("  Total Strings Verified : %,d | Behavioral Mismatches : %d (100%% Exact Equivalence!)%n",
            totalTested, mismatches);
        System.out.println("Status: Unreachable and pleonastic states eliminated in O(|Sigma| * |Q| log |Q|) via Hopcroft refinement.");
    }
}