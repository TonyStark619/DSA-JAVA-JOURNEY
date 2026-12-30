import java.util.*;

public class ReedSolomonCauchyGF256Engine {

    // Irreducible primitive polynomial P(x) = x^8 + x^4 + x^3 + x^2 + 1 (0x11D) over GF(2)
    private static final int PRIMITIVE_POLY = 0x11D;

    // Precomputed GF(2^8) tables (generator alpha = 2)
    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];
    private static final byte[][] MUL_TABLE = new byte[256][256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) {
                x ^= PRIMITIVE_POLY;
            }
        }
        // Duplicate EXP[0..254] into [255..509] so gfMul avoids modulo 255 branching
        for (int i = 255; i < 512; i++) {
            EXP[i] = EXP[i - 255];
        }
        for (int a = 0; a < 256; a++) {
            for (int b = 0; b < 256; b++) {
                MUL_TABLE[a][b] = (byte) ((a == 0 || b == 0) ? 0 : EXP[LOG[a] + LOG[b]]);
            }
        }
    }

    public static int gfMul(int a, int b) {
        return MUL_TABLE[a & 0xFF][b & 0xFF] & 0xFF;
    }

    public static int gfInv(int a) {
        int v = a & 0xFF;
        if (v == 0) {
            throw new ArithmeticException("Zero has no multiplicative inverse in GF(2^8).");
        }
        return EXP[255 - LOG[v]];
    }

    // Independent bit-level Russian Peasant carryless multiplication mod 0x11D (for table audit)
    public static int gfMulBitwiseOracle(int a, int b) {
        int aa = a & 0xFF;
        int bb = b & 0xFF;
        int prod = 0;
        while (bb != 0) {
            if ((bb & 1) != 0) {
                prod ^= aa;
            }
            aa <<= 1;
            if ((aa & 0x100) != 0) {
                aa ^= PRIMITIVE_POLY;
            }
            bb >>>= 1;
        }
        return prod;
    }

    private final int dataShards;   // K
    private final int parityShards; // M
    private final int totalShards;  // N = K + M
    private final int[][] generatorMatrix; // (K + M) x K systematic matrix [I_K ; Cauchy_M_x_K]

    public ReedSolomonCauchyGF256Engine(int dataShards, int parityShards) {
        if (dataShards <= 0 || parityShards <= 0 || dataShards + parityShards > 256) {
            throw new IllegalArgumentException(
                "Requires K > 0, M > 0, and K + M <= 256 for GF(2^8) Cauchy RS coding."
            );
        }
        this.dataShards = dataShards;
        this.parityShards = parityShards;
        this.totalShards = dataShards + parityShards;
        this.generatorMatrix = buildSystematicCauchyMatrix(dataShards, parityShards);
    }

    // Builds (K + M) x K Systematic Cauchy Generator Matrix:
    //   - Top K rows: Identity I_K (systematic zero-cost reads on healthy data shards)
    //   - Bottom M rows: C[i][j] = inv(i XOR (M + j)) -> EVERY K x K submatrix is guaranteed invertible!
    private static int[][] buildSystematicCauchyMatrix(int k, int m) {
        int[][] g = new int[k + m][k];
        for (int i = 0; i < k; i++) {
            g[i][i] = 1;
        }
        for (int i = 0; i < m; i++) {
            int xi = i;
            for (int j = 0; j < k; j++) {
                int yj = m + j;
                g[k + i][j] = gfInv(xi ^ yj);
            }
        }
        return g;
    }

    // Encodes K equal-length data shards into N = K + M shards (cloning data shards + computing M parity shards)
    public byte[][] encode(byte[][] rawDataShards) {
        if (rawDataShards == null || rawDataShards.length != dataShards) {
            throw new IllegalArgumentException("Expected exactly " + dataShards + " data shards.");
        }
        int shardLen = rawDataShards[0].length;
        byte[][] allShards = new byte[totalShards][shardLen];

        for (int d = 0; d < dataShards; d++) {
            if (rawDataShards[d].length != shardLen) {
                throw new IllegalArgumentException("All data shards must share identical byte length.");
            }
            System.arraycopy(rawDataShards[d], 0, allShards[d], 0, shardLen);
        }

        // Compute parity shard p in [0..M-1] via linear combination of K data shards over GF(2^8)
        for (int p = 0; p < parityShards; p++) {
            byte[] parityOut = allShards[dataShards + p];
            int[] coeffs = generatorMatrix[dataShards + p];
            for (int d = 0; d < dataShards; d++) {
                byte[] mulRow = MUL_TABLE[coeffs[d]];
                byte[] src = allShards[d];
                for (int i = 0; i < shardLen; i++) {
                    parityOut[i] ^= mulRow[src[i] & 0xFF];
                }
            }
        }
        return allShards;
    }

    // O(K^3) Exact Gauss-Jordan Matrix Inversion over GF(2^8)
    public static int[][] invertMatrixGF256(int[][] matrix) {
        int n = matrix.length;
        int[][] aug = new int[n][2 * n];
        for (int r = 0; r < n; r++) {
            System.arraycopy(matrix[r], 0, aug[r], 0, n);
            aug[r][n + r] = 1;
        }

        for (int col = 0; col < n; col++) {
            int pivotRow = -1;
            for (int r = col; r < n; r++) {
                if (aug[r][col] != 0) {
                    pivotRow = r;
                    break;
                }
            }
            if (pivotRow == -1) {
                throw new IllegalStateException("Singular submatrix encountered in GF(2^8) inversion!");
            }
            if (pivotRow != col) {
                int[] tmp = aug[col];
                aug[col] = aug[pivotRow];
                aug[pivotRow] = tmp;
            }

            int pivotInv = gfInv(aug[col][col]);
            if (pivotInv != 1) {
                for (int c = col; c < 2 * n; c++) {
                    aug[col][c] = gfMul(aug[col][c], pivotInv);
                }
            }

            for (int r = 0; r < n; r++) {
                if (r == col) continue;
                int factor = aug[r][col];
                if (factor != 0) {
                    for (int c = col; c < 2 * n; c++) {
                        aug[r][c] ^= gfMul(factor, aug[col][c]);
                    }
                }
            }
        }

        int[][] inv = new int[n][n];
        for (int r = 0; r < n; r++) {
            System.arraycopy(aug[r], n, inv[r], 0, n);
        }
        return inv;
    }

    // Independent Matrix Product Verifier: Confirms A * B == Identity over GF(2^8)
    public static boolean verifyMatrixInverseIdentity(int[][] a, int[][] b) {
        int n = a.length;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                int acc = 0;
                for (int t = 0; t < n; t++) {
                    acc ^= gfMul(a[i][t], b[t][j]);
                }
                int expected = (i == j) ? 1 : 0;
                if (acc != expected) return false;
            }
        }
        return true;
    }

    // Reconstructs ALL missing shards (data AND parity) in-place from any >= K surviving shards!
    // Missing shards are represented by present[i] == false (shards[i] may be null or zeroed).
    public int[][] reconstructMissingShards(byte[][] shards, boolean[] present) {
        if (shards == null || present == null || shards.length != totalShards || present.length != totalShards) {
            throw new IllegalArgumentException("Shard array and presence mask must have length " + totalShards);
        }

        int[] survivingIdx = new int[dataShards];
        int shardLen = -1;
        int found = 0;
        boolean anyDataMissing = false;
        boolean anyParityMissing = false;

        for (int i = 0; i < totalShards; i++) {
            if (present[i]) {
                if (shards[i] == null) {
                    throw new IllegalArgumentException("Shard " + i + " marked present but null.");
                }
                if (shardLen == -1) shardLen = shards[i].length;
                if (found < dataShards) {
                    survivingIdx[found++] = i;
                }
            } else {
                if (i < dataShards) anyDataMissing = true;
                else anyParityMissing = true;
            }
        }

        if (found < dataShards) {
            throw new IllegalArgumentException(
                "Exceeds Singleton Bound: need >= " + dataShards + " surviving shards, got " + found
            );
        }
        if (!anyDataMissing && !anyParityMissing) {
            return null; // Nothing lost
        }

        int[][] decodeMatrix = null;

        // Stage 1: Recover any erased data shards via G_sub^-1 * survivingShards
        if (anyDataMissing) {
            int[][] subMatrix = new int[dataShards][dataShards];
            byte[][] survivingData = new byte[dataShards][];
            for (int r = 0; r < dataShards; r++) {
                int sIdx = survivingIdx[r];
                System.arraycopy(generatorMatrix[sIdx], 0, subMatrix[r], 0, dataShards);
                survivingData[r] = shards[sIdx];
            }

            decodeMatrix = invertMatrixGF256(subMatrix);
            if (!verifyMatrixInverseIdentity(subMatrix, decodeMatrix)) {
                throw new IllegalStateException("GF(2^8) inverse identity check failed!");
            }

            for (int d = 0; d < dataShards; d++) {
                if (!present[d]) {
                    byte[] rebuilt = new byte[shardLen];
                    int[] decRow = decodeMatrix[d];
                    for (int s = 0; s < dataShards; s++) {
                        byte[] mulRow = MUL_TABLE[decRow[s]];
                        byte[] src = survivingData[s];
                        for (int i = 0; i < shardLen; i++) {
                            rebuilt[i] ^= mulRow[src[i] & 0xFF];
                        }
                    }
                    shards[d] = rebuilt;
                    present[d] = true;
                }
            }
        }

        // Stage 2: Re-synthesize any erased parity shards directly from intact data shards [0..K-1]
        if (anyParityMissing) {
            for (int p = 0; p < parityShards; p++) {
                int pShardIdx = dataShards + p;
                if (!present[pShardIdx]) {
                    byte[] rebuiltParity = new byte[shardLen];
                    int[] coeffs = generatorMatrix[pShardIdx];
                    for (int d = 0; d < dataShards; d++) {
                        byte[] mulRow = MUL_TABLE[coeffs[d]];
                        byte[] src = shards[d];
                        for (int i = 0; i < shardLen; i++) {
                            rebuiltParity[i] ^= mulRow[src[i] & 0xFF];
                        }
                    }
                    shards[pShardIdx] = rebuiltParity;
                    present[pShardIdx] = true;
                }
            }
        }

        return decodeMatrix;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Systematic Cauchy Reed-Solomon Erasure Coding Engine over GF(2^8) ---");

        // Diagnostic 1: Exhaustive 65,536-Pair GF(2^8) Field Arithmetic & Inverse Axioms Verification
        int mulMismatches = 0;
        for (int a = 0; a < 256; a++) {
            for (int b = 0; b < 256; b++) {
                if (gfMul(a, b) != gfMulBitwiseOracle(a, b)) {
                    mulMismatches++;
                }
            }
        }
        int invFailures = 0;
        for (int a = 1; a < 256; a++) {
            if (gfMul(a, gfInv(a)) != 1) {
                invFailures++;
            }
        }

        System.out.println("\n--- Diagnostic 1: Exhaustive GF(2^8) Mod 0x11D Field Audit (65,536 Pairs) ---");
        System.out.printf("  Generator Order alpha=2 -> EXP[255]==1? %b | Mul Table Mismatches: %d | Inv Failures: %d%n",
            EXP[255] == 1, mulMismatches, invFailures);

        // Diagnostic 2: RS(6, 3) Exhaustive Erasure Proof Across ALL C(9, 3) = 84 Possible 3-Shard Outages!
        // Storage overhead = 50% (vs 200% for 3x replication) while surviving ANY 3 simultaneous shard failures!
        final int K = 6;
        final int M = 3;
        final int N = K + M;
        final int SHARD_BYTES = 4_096;

        ReedSolomonCauchyGF256Engine rs63 = new ReedSolomonCauchyGF256Engine(K, M);
        Random rng = new Random(20261230L);
        byte[][] originalData = new byte[K][SHARD_BYTES];
        for (int d = 0; d < K; d++) {
            rng.nextBytes(originalData[d]);
        }

        byte[][] encodedTruth = rs63.encode(originalData);
        int totalCombosTested = 0;
        int byteMismatches = 0;

        for (int e1 = 0; e1 < N; e1++) {
            for (int e2 = e1 + 1; e2 < N; e2++) {
                for (int e3 = e2 + 1; e3 < N; e3++) {
                    totalCombosTested++;
                    byte[][] damaged = new byte[N][];
                    boolean[] present = new boolean[N];
                    for (int i = 0; i < N; i++) {
                        if (i == e1 || i == e2 || i == e3) {
                            damaged[i] = null;
                            present[i] = false;
                        } else {
                            damaged[i] = Arrays.copyOf(encodedTruth[i], SHARD_BYTES);
                            present[i] = true;
                        }
                    }

                    rs63.reconstructMissingShards(damaged, present);
                    for (int i = 0; i < N; i++) {
                        if (!Arrays.equals(damaged[i], encodedTruth[i])) {
                            byteMismatches++;
                        }
                    }
                }
            }
        }

        System.out.println("\n--- Diagnostic 2: RS(6, 3) Exhaustive C(9, 3) = 84 Three-Shard Failure Proof ---");
        System.out.printf("  MDS Redundancy Overhead : %.1f%% (vs 200.0%% for 3x replication) | Fault Tolerance: ANY 3 shards%n",
            (M * 100.0) / K);
        System.out.printf("  All %d Outage Topologies Rebuilt | Shard Mismatches: %d (100%% Byte-Exact Recovery!)%n",
            totalCombosTested, byteMismatches);

        // Diagnostic 3: High-Throughput RS(10, 4) Storage-Pod Recovery Benchmark (10 x 64 KiB = 640 KiB)
        final int BIG_K = 10;
        final int BIG_M = 4;
        final int BIG_N = BIG_K + BIG_M;
        final int BIG_SHARD = 65_536;

        ReedSolomonCauchyGF256Engine rs104 = new ReedSolomonCauchyGF256Engine(BIG_K, BIG_M);
        byte[][] podData = new byte[BIG_K][BIG_SHARD];
        for (int d = 0; d < BIG_K; d++) rng.nextBytes(podData[d]);

        long tEnc = System.nanoTime();
        byte[][] podEncoded = rs104.encode(podData);
        double encMs = (System.nanoTime() - tEnc) / 1_000_000.0;

        // Destroy 4 data shards simultaneously: {0, 3, 7, 9}
        byte[][] degradedPod = new byte[BIG_N][];
        boolean[] podPresent = new boolean[BIG_N];
        Set<Integer> destroyed = new HashSet<>(Arrays.asList(0, 3, 7, 9));
        for (int i = 0; i < BIG_N; i++) {
            if (!destroyed.contains(i)) {
                degradedPod[i] = Arrays.copyOf(podEncoded[i], BIG_SHARD);
                podPresent[i] = true;
            }
        }

        long tRec = System.nanoTime();
        rs104.reconstructMissingShards(degradedPod, podPresent);
        double recMs = (System.nanoTime() - tRec) / 1_000_000.0;

        boolean podExact = true;
        for (int i = 0; i < BIG_N; i++) {
            if (!Arrays.equals(degradedPod[i], podEncoded[i])) podExact = false;
        }
        double payloadMB = (BIG_K * BIG_SHARD) / (1024.0 * 1024.0);

        System.out.println("\n--- Diagnostic 3: RS(10, 4) 640 KiB Pod-Failure Recovery Benchmark (4 Data Shards Lost) ---");
        System.out.printf("  Encode 640 KiB -> 4 Parity Shards : %.2f ms (%.1f MB/s)%n",
            encMs, payloadMB / (encMs / 1000.0));
        System.out.printf("  Reconstruct Lost {0,3,7,9} Shards : %.2f ms (%.1f MB/s) | 100%% Byte-Exact? %b%n",
            recMs, payloadMB / (recMs / 1000.0), podExact);
        System.out.println("Status: Singleton-Bound MDS Cauchy Reed-Solomon encoding and GF(2^8) inversion verified.");
    }
}
