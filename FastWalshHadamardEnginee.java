import java.util.*;

public class FastWalshHadamardEnginee {

    public enum BitwiseOp {
        XOR,
        OR,
        AND
    }

    private static void validatePowerOfTwo(int n) {
        if (n <= 0 || (n & (n - 1)) != 0) {
            throw new IllegalArgumentException("Array length must be a strictly positive power of 2, got: " + n);
        }
    }

    // O(N log N) - Unified In-Place Kronecker Butterfly Transform for XOR (Hadamard), OR (Zeta/Mobius), and AND
    public static void executeFWHT(long[] data, BitwiseOp op, boolean inverse) {
        int n = data.length;
        validatePowerOfTwo(n);

        for (int half = 1; half < n; half <<= 1) {
            int step = half << 1;
            for (int i = 0; i < n; i += step) {
                for (int j = 0; j < half; j++) {
                    long u = data[i + j];
                    long v = data[i + j + half];

                    if (op == BitwiseOp.XOR) {
                        data[i + j] = u + v;
                        data[i + j + half] = u - v;
                    } else if (op == BitwiseOp.OR) {
                        // Forward: Subset Zeta sum; Inverse: Subset Mobius inversion
                        data[i + j + half] = inverse ? (v - u) : (v + u);
                    } else {
                        // Forward: Superset Zeta sum; Inverse: Superset Mobius inversion
                        data[i + j] = inverse ? (u - v) : (u + v);
                    }
                }
            }
        }

        if (op == BitwiseOp.XOR && inverse) {
            for (int i = 0; i < n; i++) {
                data[i] /= n;
            }
        }
    }

    // O(N log N) - Exact Bitwise Convolution: C[k] = sum_{i (op) j == k} A[i] * B[j]
    public static long[] convolve(long[] a, long[] b, BitwiseOp op) {
        int rawSize = Math.max(a.length, b.length);
        int n = 1;
        while (n < rawSize) {
            n <<= 1;
        }

        long[] fa = Arrays.copyOf(a, n);
        long[] fb = Arrays.copyOf(b, n);

        executeFWHT(fa, op, false);
        executeFWHT(fb, op, false);

        for (int i = 0; i < n; i++) {
            fa[i] *= fb[i];
        }

        executeFWHT(fa, op, true);
        return fa;
    }

    // O(N^2) - Direct Brute-Force Oracle for 100% Parity Verification
    private static long[] bruteForceConvolve(long[] a, long[] b, BitwiseOp op) {
        int n = a.length;
        long[] out = new long[n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                int idx = (op == BitwiseOp.XOR) ? (i ^ j) : (op == BitwiseOp.OR ? (i | j) : (i & j));
                out[idx] += a[i] * b[j];
            }
        }
        return out;
    }

    // O(N log N) - Normalized Orthonormal Walsh-Hadamard Rotation (H_N / sqrt(N))
    // Self-inverse (H^2 = I), preserves exact L2 norm (Parseval's Identity), and flattens outlier spikes!
    public static void applyNormalizedHadamardRotation(double[] vec) {
        int n = vec.length;
        validatePowerOfTwo(n);

        for (int half = 1; half < n; half <<= 1) {
            int step = half << 1;
            for (int i = 0; i < n; i += step) {
                for (int j = 0; j < half; j++) {
                    double u = vec[i + j];
                    double v = vec[i + j + half];
                    vec[i + j] = u + v;
                    vec[i + j + half] = u - v;
                }
            }
        }

        double invSqrtN = 1.0 / Math.sqrt(n);
        for (int i = 0; i < n; i++) {
            vec[i] *= invSqrtN;
        }
    }

    private static double computeL2Norm(double[] vec) {
        double sumSq = 0.0;
        for (double v : vec) sumSq += v * v;
        return Math.sqrt(sumSq);
    }

    private static double computeMaxAbs(double[] vec) {
        double maxAbs = 0.0;
        for (double v : vec) maxAbs = Math.max(maxAbs, Math.abs(v));
        return maxAbs;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Fast Walsh-Hadamard Transform (FWHT) Bitwise & Rotation Engine ---");

        // Diagnostic 1: Exact O(N log N) XOR, OR, and AND Bitwise Convolutions vs O(N^2) Oracle
        int n = 256; // 8-bit mask space (2^8 = 256 states)
        Random rng = new Random(20261202L);
        long[] seqA = new long[n];
        long[] seqB = new long[n];
        for (int i = 0; i < n; i++) {
            seqA[i] = rng.nextInt(41) - 20; // Signed integer weights in [-20..20]
            seqB[i] = rng.nextInt(41) - 20;
        }

        System.out.println("\n--- Diagnostic 1: Bitwise Convolution Verification (N = 256 Masks) ---");
        for (BitwiseOp op : BitwiseOp.values()) {
            long[] fwhtResult = convolve(seqA, seqB, op);
            long[] bruteResult = bruteForceConvolve(seqA, seqB, op);
            boolean exactMatch = Arrays.equals(fwhtResult, bruteResult);
            System.out.printf(
                "  %-3s Convolution | Sample C[0]=%8d, C[255]=%8d | 100%% Oracle Parity: %b%n",
                op.name(), fwhtResult[0], fwhtResult[n - 1], exactMatch
            );
        }

        // Diagnostic 2: Orthonormal Hadamard Rotation (LLM Quantization Outlier Smoothing / FJLT)
        System.out.println("\n--- Diagnostic 2: Orthonormal Hadamard Outlier Dispersion (N = 64 Channels) ---");
        double[] activationVec = new double[64];
        Arrays.fill(activationVec, 0.25);
        activationVec[7] = 64.0; // Extreme activation outlier spike (256x baseline!)
        double[] originalCopy = Arrays.copyOf(activationVec, activationVec.length);

        double normBefore = computeL2Norm(activationVec);
        double peakBefore = computeMaxAbs(activationVec);

        // Forward Orthonormal Rotation
        applyNormalizedHadamardRotation(activationVec);
        double normAfter = computeL2Norm(activationVec);
        double peakAfter = computeMaxAbs(activationVec);

        // Apply the EXACT same transform a second time to verify self-inverse recovery (H^2 = I)
        applyNormalizedHadamardRotation(activationVec);
        double maxRoundtripErr = 0.0;
        for (int i = 0; i < activationVec.length; i++) {
            maxRoundtripErr = Math.max(maxRoundtripErr, Math.abs(activationVec[i] - originalCopy[i]));
        }

        System.out.printf("  Before Rotation | L2 Norm: %.6f | Peak Channel Outlier : %.4f%n", normBefore, peakBefore);
        System.out.printf("  After  Rotation | L2 Norm: %.6f | Peak Channel Outlier : %.4f (%.2fx Flattened!)%n",
            normAfter, peakAfter, peakBefore / peakAfter);
        System.out.printf("  Involution Check (H * H * x == x)   | Max Roundtrip Error  : %.2e%n", maxRoundtripErr);

        System.out.println("\nStatus: O(N^2) bitwise convolutions collapsed to O(N log N) and L2-preserving Hadamard rotation verified.");
    }
}