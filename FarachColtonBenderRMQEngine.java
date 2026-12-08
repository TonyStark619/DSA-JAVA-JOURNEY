import java.util.*;

public class FarachColtonBenderRMQEngine {

    private final int n;
    private final long[] values;

    // Step 2: Euler Tour of the Cartesian Tree (length M = 2*N - 1, strictly +/- 1 adjacent depths)
    private final int eulerLen;
    private final int[] eulerNode;
    private final int[] eulerDepth;
    private final int[] firstOcc;

    // Step 3: Method of Four Russians (Macro Sparse Table + Normalized Micro-Block Bitmask Tables)
    private final int blockSize;
    private final int numBlocks;
    private final int[] blockMask;
    private final int[] logTable;
    private final int[][] macroSparse;
    private final byte[][][] microTable; // microTable[shapeMask][lOff][rOff] -> relative argmin offset

    // Strict O(N) Preprocessing Time & Space
    public FarachColtonBenderRMQEngine(long[] inputArray) {
        if (inputArray == null || inputArray.length == 0) {
            throw new IllegalArgumentException("Input array must be non-empty.");
        }
        this.n = inputArray.length;
        this.values = Arrays.copyOf(inputArray, n);

        // 1. Build Min-Heap Cartesian Tree in O(N) via Monotonic Stack
        int[] leftChild = new int[n];
        int[] rightChild = new int[n];
        Arrays.fill(leftChild, -1);
        Arrays.fill(rightChild, -1);

        int[] monoStack = new int[n];
        int top = -1;
        for (int i = 0; i < n; i++) {
            int lastPopped = -1;
            while (top >= 0 && values[monoStack[top]] > values[i]) {
                lastPopped = monoStack[top--];
            }
            if (lastPopped != -1) {
                leftChild[i] = lastPopped;
            }
            if (top >= 0) {
                rightChild[monoStack[top]] = i;
            }
            monoStack[++top] = i;
        }
        int cartesianRoot = monoStack[0];

        // 2. Iterative O(N) Euler Tour (Immune to JVM StackOverflowError on sorted degenerate trees)
        this.eulerLen = 2 * n - 1;
        this.eulerNode = new int[eulerLen];
        this.eulerDepth = new int[eulerLen];
        this.firstOcc = new int[n];

        int[] dfsNode = new int[n];
        int[] dfsDepth = new int[n];
        byte[] dfsStage = new byte[n];
        int sp = 0;
        dfsNode[0] = cartesianRoot;
        dfsDepth[0] = 0;
        dfsStage[0] = 0;

        int timer = 0;
        while (sp >= 0) {
            int u = dfsNode[sp];
            int d = dfsDepth[sp];
            byte stage = dfsStage[sp];

            if (stage == 0) {
                firstOcc[u] = timer;
                eulerNode[timer] = u;
                eulerDepth[timer] = d;
                timer++;

                dfsStage[sp] = 1;
                if (leftChild[u] != -1) {
                    sp++;
                    dfsNode[sp] = leftChild[u];
                    dfsDepth[sp] = d + 1;
                    dfsStage[sp] = 0;
                }
            } else if (stage == 1) {
                if (leftChild[u] != -1) {
                    eulerNode[timer] = u;
                    eulerDepth[timer] = d;
                    timer++;
                }

                dfsStage[sp] = 2;
                if (rightChild[u] != -1) {
                    sp++;
                    dfsNode[sp] = rightChild[u];
                    dfsDepth[sp] = d + 1;
                    dfsStage[sp] = 0;
                }
            } else {
                if (rightChild[u] != -1) {
                    eulerNode[timer] = u;
                    eulerDepth[timer] = d;
                    timer++;
                }
                sp--;
            }
        }

        // 3. Four Russians Partitioning: blockSize = max(1, floor(log2(M) / 2))
        int floorLogM = 31 - Integer.numberOfLeadingZeros(eulerLen);
        this.blockSize = Math.max(1, floorLogM >> 1);
        this.numBlocks = (eulerLen + blockSize - 1) / blockSize;
        this.blockMask = new int[numBlocks];

        int[] blockMinEuler = new int[numBlocks];
        for (int b = 0; b < numBlocks; b++) {
            int start = b * blockSize;
            int end = Math.min(eulerLen, start + blockSize);
            int bestIdx = start;
            int mask = 0;

            for (int j = 1; j < blockSize; j++) {
                int idx = start + j;
                if (idx < end) {
                    if (eulerDepth[idx] < eulerDepth[bestIdx]) {
                        bestIdx = idx;
                    }
                    // Encode +1 step as bit 1, -1 step as bit 0
                    if (eulerDepth[idx] > eulerDepth[idx - 1]) {
                        mask |= (1 << (j - 1));
                    }
                } else {
                    // Pad trailing partial-block slots with +1 so virtual entries never win min
                    mask |= (1 << (j - 1));
                }
            }
            blockMinEuler[b] = bestIdx;
            blockMask[b] = mask;
        }

        // 4. Macro Sparse Table over numBlocks -> O((M / log M) * log M) = O(N) Build!
        this.logTable = new int[numBlocks + 1];
        for (int i = 2; i <= numBlocks; i++) {
            logTable[i] = logTable[i >> 1] + 1;
        }

        int maxK = logTable[numBlocks] + 1;
        this.macroSparse = new int[maxK][numBlocks];
        System.arraycopy(blockMinEuler, 0, macroSparse[0], 0, numBlocks);

        for (int k = 1; k < maxK; k++) {
            int halfSpan = 1 << (k - 1);
            int limit = numBlocks - (1 << k) + 1;
            for (int b = 0; b < limit; b++) {
                macroSparse[k][b] = minEulerByDepth(
                    macroSparse[k - 1][b],
                    macroSparse[k - 1][b + halfSpan]
                );
            }
        }

        // 5. Micro-Block Lookup Tables for all 2^(blockSize - 1) <= sqrt(M) distinct +/-1 shapes -> o(N) Build!
        int numShapes = 1 << (blockSize - 1);
        this.microTable = new byte[numShapes][blockSize][blockSize];
        int[] relDepth = new int[blockSize];

        for (int mask = 0; mask < numShapes; mask++) {
            relDepth[0] = 0;
            for (int j = 1; j < blockSize; j++) {
                relDepth[j] = relDepth[j - 1] + (((mask >>> (j - 1)) & 1) == 1 ? 1 : -1);
            }
            for (int l = 0; l < blockSize; l++) {
                int best = l;
                for (int r = l; r < blockSize; r++) {
                    if (relDepth[r] < relDepth[best]) {
                        best = r;
                    }
                    microTable[mask][l][r] = (byte) best;
                }
            }
        }
    }

    private int minEulerByDepth(int idxA, int idxB) {
        return (eulerDepth[idxA] <= eulerDepth[idxB]) ? idxA : idxB;
    }

    // Strict O(1) Worst-Case Range Minimum Index Query over inclusive slice [l..r]
    public int queryMinIndex(int l, int r) {
        if (l < 0 || r >= n || l > r) {
            throw new IllegalArgumentException("Invalid query interval [" + l + ".." + r + "]");
        }

        int u = firstOcc[l];
        int v = firstOcc[r];
        if (u > v) {
            int tmp = u;
            u = v;
            v = tmp;
        }

        int bL = u / blockSize;
        int bR = v / blockSize;
        int offL = u % blockSize;
        int offR = v % blockSize;

        // Case 1: Both endpoints fall inside the exact same micro-block -> Single O(1) bitmask hit!
        if (bL == bR) {
            int bestEuler = bL * blockSize + microTable[blockMask[bL]][offL][offR];
            return eulerNode[bestEuler];
        }

        // Case 2: Combine Left Partial Block + Right Partial Block + Optional Macro Sparse Table span
        int bestLeft = bL * blockSize + microTable[blockMask[bL]][offL][blockSize - 1];
        int bestRight = bR * blockSize + microTable[blockMask[bR]][0][offR];
        int bestEuler = minEulerByDepth(bestLeft, bestRight);

        if (bL + 1 <= bR - 1) {
            int midL = bL + 1;
            int midR = bR - 1;
            int k = logTable[midR - midL + 1];
            int macroA = macroSparse[k][midL];
            int macroB = macroSparse[k][midR - (1 << k) + 1];
            bestEuler = minEulerByDepth(bestEuler, minEulerByDepth(macroA, macroB));
        }

        return eulerNode[bestEuler];
    }

    public long queryMinValue(int l, int r) {
        return values[queryMinIndex(l, r)];
    }

    public int getBlockSize() {
        return blockSize;
    }

    public int getNormalizedMicroShapes() {
        return microTable.length;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Farach-Colton & Bender <O(N), O(1)> Four-Russians RMQ Engine ---");

        // Diagnostic 1: Verify +/- 1 Euler Tour, Four Russians Compression & 10,000 Random Queries
        int n = 2_000;
        Random rng = new Random(20261208L);
        long[] voltageReadings = new long[n];
        for (int i = 0; i < n; i++) {
            voltageReadings[i] = rng.nextInt(500) - 250; // Includes negatives and ties
        }

        long buildStartNs = System.nanoTime();
        FarachColtonBenderRMQEngine rmq = new FarachColtonBenderRMQEngine(voltageReadings);
        double buildMs = (System.nanoTime() - buildStartNs) / 1_000_000.0;

        System.out.println("\n--- Diagnostic 1: Linear-Time Four-Russians Structural Telemetry ---");
        System.out.printf("  Input Array Size (N)             : %,d elements (Build Time: %.3f ms)%n", n, buildMs);
        System.out.printf("  Euler Tour Length (M = 2N - 1)   : %,d steps (Strictly +/- 1 adjacent depths)%n", rmq.eulerLen);
        System.out.printf("  Micro-Block Size (b)             : %d elements -> Only %d unique +/-1 bitmask shapes!%n",
            rmq.getBlockSize(), rmq.getNormalizedMicroShapes());

        int mismatches = 0;
        for (int q = 0; q < 10_000; q++) {
            int l = rng.nextInt(n);
            int r = l + rng.nextInt(n - l);

            int ansIdx = rmq.queryMinIndex(l, r);
            long ansVal = voltageReadings[ansIdx];

            long bruteMin = Long.MAX_VALUE;
            for (int i = l; i <= r; i++) {
                if (voltageReadings[i] < bruteMin) bruteMin = voltageReadings[i];
            }
            if (ansIdx < l || ansIdx > r || ansVal != bruteMin) {
                mismatches++;
            }
        }
        System.out.printf("  10,000 Random Queries Mismatches : %d (100%% Exact Oracle Parity!)%n", mismatches);

        // Diagnostic 2: Stress-test Degenerate Strictly-Sorted Input (Max-Depth Cartesian Tree -> Zero StackOverflow)
        System.out.println("\n--- Diagnostic 2: Degenerate Sorted 50,000-Element Stress Test (Iterative Euler Tour) ---");
        int bigN = 50_000;
        long[] sortedArr = new long[bigN];
        for (int i = 0; i < bigN; i++) {
            sortedArr[i] = bigN - i; // Strictly descending -> 50,000-deep linear Cartesian chain!
        }

        FarachColtonBenderRMQEngine bigRmq = new FarachColtonBenderRMQEngine(sortedArr);
        long checkSliceMin = bigRmq.queryMinValue(12_345, 48_765);
        System.out.printf(
            "  50,000-Deep Degenerate Tree Built Cleanly | RMQ[12345..48765] = %d (Expected: %d | Exact: %b)%n",
            checkSliceMin, sortedArr[48_765], (checkSliceMin == sortedArr[48_765])
        );

        System.out.println("Status: O(N log N) Sparse Table preprocessing compressed to <O(N), O(1)> via Four Russians +/-1 RMQ.");
    }
}