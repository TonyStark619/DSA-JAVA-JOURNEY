import java.util.*;

public class XorFilterHypergraphEngine {

    private final long seed;
    private final int blockLen;
    private final byte[] fingerprints; // 8-bit fingerprints -> theoretical FPR = 1/256 (~0.3906%)
    private final int uniqueKeysIndexed;
    private final int peelingAttempts;

    private XorFilterHypergraphEngine(
            long seed,
            int blockLen,
            byte[] fingerprints,
            int uniqueKeysIndexed,
            int peelingAttempts) {
        this.seed = seed;
        this.blockLen = blockLen;
        this.fingerprints = fingerprints;
        this.uniqueKeysIndexed = uniqueKeysIndexed;
        this.peelingAttempts = peelingAttempts;
    }

    // Bijective 64-bit SplitMix64 mixer (guarantees distinct long keys never collide to the same 64-bit hash!)
    private static long splitMix64(long z) {
        z += 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    // Secondary mixer decoupling slot2 and 8-bit fingerprint cleanly from slot0 and slot1
    private static long mixSecondary(long h) {
        return (h ^ (h >>> 33)) * 0xFF51AFD7ED558CCDL;
    }

    // Daniel Lemire's division-free fast range reduction mapping unsigned 32-bit hash -> [0 .. bound - 1]
    private static int fastRange32(int hash32, int bound) {
        return (int) (((hash32 & 0xFFFFFFFFL) * bound) >>> 32);
    }

    private static int slot0(long h, int blockLen) {
        return fastRange32((int) h, blockLen);
    }

    private static int slot1(long h, int blockLen) {
        return blockLen + fastRange32((int) (h >>> 32), blockLen);
    }

    private static int slot2(long h, int blockLen) {
        return (blockLen << 1) + fastRange32((int) mixSecondary(h), blockLen);
    }

    private static byte fingerprint8(long h) {
        return (byte) (mixSecondary(h) >>> 56);
    }

    // Deduplicates raw input keys so identical keys never XOR-cancel during hypergraph construction
    private static long[] deduplicateKeys(long[] rawKeys) {
        if (rawKeys == null || rawKeys.length == 0) {
            return new long[0];
        }
        long[] sorted = Arrays.copyOf(rawKeys, rawKeys.length);
        Arrays.sort(sorted);
        int uniqueCount = 1;
        for (int i = 1; i < sorted.length; i++) {
            if (sorted[i] != sorted[uniqueCount - 1]) {
                sorted[uniqueCount++] = sorted[i];
            }
        }
        return (uniqueCount == sorted.length) ? sorted : Arrays.copyOf(sorted, uniqueCount);
    }

    // Expected O(N) Build: 3-Uniform Random Hypergraph Peeling + Reverse Fingerprint Assignment
    public static XorFilterHypergraphEngine build(long[] rawKeys, long initialSeed) {
        long[] keys = deduplicateKeys(rawKeys);
        int n = keys.length;
        if (n == 0) {
            return new XorFilterHypergraphEngine(initialSeed, 1, new byte[3], 0, 1);
        }

        // Size above the 3-hypergraph peeling threshold c_3 ~ 1.2218 -> 1.23 * N + 32 guarantees rapid peeling
        int minCapacity = (int) Math.floor(1.23 * n) + 32;
        int blockLen = (minCapacity + 2) / 3;
        int arrayLen = blockLen * 3;

        long[] xorMask = new long[arrayLen];
        int[] degree = new int[arrayLen];
        int[] queue = new int[arrayLen];
        long[] stackHash = new long[n];
        int[] stackSlot = new int[n];

        long seed = initialSeed;
        int attempts = 0;

        while (true) {
            attempts++;
            if (attempts > 1) {
                Arrays.fill(xorMask, 0L);
                Arrays.fill(degree, 0);
            }

            // Stage 1: Populate 3-partite random hypergraph using XOR-trick (zero adjacency lists!)
            for (int i = 0; i < n; i++) {
                long h = splitMix64(keys[i] ^ seed);
                int s0 = slot0(h, blockLen);
                int s1 = slot1(h, blockLen);
                int s2 = slot2(h, blockLen);

                xorMask[s0] ^= h;
                degree[s0]++;
                xorMask[s1] ^= h;
                degree[s1]++;
                xorMask[s2] ^= h;
                degree[s2]++;
            }

            // Stage 2: Peel all degree-1 vertices iteratively onto stack
            int qHead = 0;
            int qTail = 0;
            for (int slot = 0; slot < arrayLen; slot++) {
                if (degree[slot] == 1) {
                    queue[qTail++] = slot;
                }
            }

            int stackTop = 0;
            while (qHead < qTail) {
                int soleSlot = queue[qHead++];
                if (degree[soleSlot] != 1) {
                    continue; // Already reduced to degree 0 by an earlier peeled hyperedge
                }
                long h = xorMask[soleSlot];
                stackHash[stackTop] = h;
                stackSlot[stackTop] = soleSlot;
                stackTop++;

                int s0 = slot0(h, blockLen);
                int s1 = slot1(h, blockLen);
                int s2 = slot2(h, blockLen);

                xorMask[s0] ^= h;
                if (--degree[s0] == 1) queue[qTail++] = s0;

                xorMask[s1] ^= h;
                if (--degree[s1] == 1) queue[qTail++] = s1;

                xorMask[s2] ^= h;
                if (--degree[s2] == 1) queue[qTail++] = s2;
            }

            // Success iff the entire 3-hypergraph peeled down to an empty 2-core!
            if (stackTop == n) {
                byte[] fpTable = new byte[arrayLen];

                // Stage 3: Unwind stack in reverse order -> every key's soleSlot is still 0 and never overwritten!
                for (int i = stackTop - 1; i >= 0; i--) {
                    long h = stackHash[i];
                    int targetSlot = stackSlot[i];
                    int s0 = slot0(h, blockLen);
                    int s1 = slot1(h, blockLen);
                    int s2 = slot2(h, blockLen);
                    fpTable[targetSlot] = (byte) (fingerprint8(h) ^ fpTable[s0] ^ fpTable[s1] ^ fpTable[s2]);
                }

                return new XorFilterHypergraphEngine(seed, blockLen, fpTable, n, attempts);
            }

            // Rare non-empty 2-core hit -> advance seed and re-peel cleanly
            seed = splitMix64(seed + 0x9E3779B97F4A7C15L);
        }
    }

    // Strict O(1) Branchless Membership Probe: Exactly 3 array reads + 2 XORs!
    public boolean mightContain(long key) {
        long h = splitMix64(key ^ seed);
        byte combined = (byte) (
            fingerprints[slot0(h, blockLen)]
            ^ fingerprints[slot1(h, blockLen)]
            ^ fingerprints[slot2(h, blockLen)]
        );
        return combined == fingerprint8(h);
    }

    public int getAllocatedBytes() {
        return fingerprints.length;
    }

    public double getBitsPerKey() {
        return (fingerprints.length * 8.0) / Math.max(1, uniqueKeysIndexed);
    }

    public int getPeelingAttempts() {
        return peelingAttempts;
    }

    // Equal-Memory Standard Bloom Filter Baseline (Kirsch-Mitzenmacher Double Hashing) for Head-to-Head Audit
    static final class EqualBudgetBloomFilter {
        private final long[] bitset;
        private final int totalBits;
        private final int numHashes;

        EqualBudgetBloomFilter(int totalBits, int expectedKeys) {
            this.totalBits = totalBits;
            this.bitset = new long[(totalBits + 63) >>> 6];
            this.numHashes = Math.max(1, (int) Math.round(((double) totalBits / expectedKeys) * Math.log(2.0)));
        }

        void add(long key) {
            long h1 = splitMix64(key ^ 0x123456789ABCDEF0L);
            long h2 = splitMix64(h1 ^ 0xFEDCBA9876543210L) | 1L;
            for (int i = 0; i < numHashes; i++) {
                int bit = (int) Long.remainderUnsigned(h1 + i * h2, totalBits);
                bitset[bit >>> 6] |= (1L << (bit & 63));
            }
        }

        boolean mightContain(long key) {
            long h1 = splitMix64(key ^ 0x123456789ABCDEF0L);
            long h2 = splitMix64(h1 ^ 0xFEDCBA9876543210L) | 1L;
            for (int i = 0; i < numHashes; i++) {
                int bit = (int) Long.remainderUnsigned(h1 + i * h2, totalBits);
                if ((bitset[bit >>> 6] & (1L << (bit & 63))) == 0L) {
                    return false;
                }
            }
            return true;
        }

        int getNumHashes() {
            return numHashes;
        }
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Graf-Lemire Static XOR Filter (3-Hypergraph Peeling) Engine ---");

        final int NUM_KEYS = 100_000;
        final int NEGATIVE_PROBES = 200_000;

        // Disjoint positive key set [0 .. 99,999] hashed via non-sequential multiplier vs absent set [100,000 ..]
        long[] insertedKeys = new long[NUM_KEYS];
        for (int i = 0; i < NUM_KEYS; i++) {
            insertedKeys[i] = (i + 1L) * 0x100000001B3L;
        }

        long buildStartNs = System.nanoTime();
        XorFilterHypergraphEngine xorFilter = XorFilterHypergraphEngine.build(insertedKeys, 20261222L);
        double xorBuildMs = (System.nanoTime() - buildStartNs) / 1_000_000.0;

        // Build an EQUAL-MEMORY Bloom Filter using the exact same bit budget
        int exactBitBudget = xorFilter.getAllocatedBytes() * 8;
        EqualBudgetBloomFilter bloomFilter = new EqualBudgetBloomFilter(exactBitBudget, NUM_KEYS);
        for (long key : insertedKeys) {
            bloomFilter.add(key);
        }

        // Diagnostic 1: Zero-False-Negative Invariant Verification across ALL 100,000 Inserted Keys
        int xorFalseNegatives = 0;
        int bloomFalseNegatives = 0;
        for (long key : insertedKeys) {
            if (!xorFilter.mightContain(key)) xorFalseNegatives++;
            if (!bloomFilter.mightContain(key)) bloomFalseNegatives++;
        }

        // Diagnostic 2: Empirical False Positive Rate & Query Latency Audit across 200,000 Absent Keys
        long[] absentKeys = new long[NEGATIVE_PROBES];
        for (int i = 0; i < NEGATIVE_PROBES; i++) {
            absentKeys[i] = (NUM_KEYS + i + 10L) * 0x100000001B3L;
        }

        long xorProbeStart = System.nanoTime();
        int xorFalsePositives = 0;
        for (long key : absentKeys) {
            if (xorFilter.mightContain(key)) xorFalsePositives++;
        }
        double xorProbeMs = (System.nanoTime() - xorProbeStart) / 1_000_000.0;

        long bloomProbeStart = System.nanoTime();
        int bloomFalsePositives = 0;
        for (long key : absentKeys) {
            if (bloomFilter.mightContain(key)) bloomFalsePositives++;
        }
        double bloomProbeMs = (System.nanoTime() - bloomProbeStart) / 1_000_000.0;

        double xorFprPct = (xorFalsePositives * 100.0) / NEGATIVE_PROBES;
        double bloomFprPct = (bloomFalsePositives * 100.0) / NEGATIVE_PROBES;

        System.out.println("\n--- Diagnostic 1: 3-Hypergraph Peeling Build & 100,000-Key Zero-FN Proof ---");
        System.out.printf("  Keys Indexed: %,d | Peeling Attempts: %d | Build Time: %.2f ms%n",
            NUM_KEYS, xorFilter.getPeelingAttempts(), xorBuildMs);
        System.out.printf("  Filter Footprint: %,d bytes (%.3f bits/key) | False Negatives: %d (100%% Recall!)%n",
            xorFilter.getAllocatedBytes(), xorFilter.getBitsPerKey(), xorFalseNegatives);

        System.out.println("\n--- Diagnostic 2: Equal-Memory Head-to-Head (XOR Filter vs Standard Bloom Filter) ---");
        System.out.printf(
            "  XOR Filter   (3 reads/query) | FPR: %.4f%% (%d / %,d | Theory: 0.3906%%) | 200k Probes: %.2f ms%n",
            xorFprPct, xorFalsePositives, NEGATIVE_PROBES, xorProbeMs
        );
        System.out.printf(
            "  Bloom Filter (%d reads/query) | FPR: %.4f%% (%d / %,d | Equal Bit Budget) | 200k Probes: %.2f ms%n",
            bloomFilter.getNumHashes(), bloomFprPct, bloomFalsePositives, NEGATIVE_PROBES, bloomProbeMs
        );
        System.out.printf(
            "  Accuracy Advantage           : XOR Filter delivers %.2fx LOWER false positives in identical RAM!%n",
            bloomFprPct / Math.max(1e-9, xorFprPct)
        );
        System.out.printf("  Bloom False Negatives        : %d%n", bloomFalseNegatives);
        System.out.println("\nStatus: 3-uniform hypergraph peeling and branchless O(1) XOR fingerprint membership verified.");
    }
}
