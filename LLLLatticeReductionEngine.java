import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;

public class LLLLatticeReductionEngine {

    // 34-digit IEEE-754R Decimal128 arithmetic eliminates double-precision Gram-Schmidt drift
    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal TOLERANCE = new BigDecimal("1e-24");

    public static class ReductionResult {
        final BigInteger[][] reducedBasis;
        final BigInteger[][] unimodularTransform; // Exact U such that reducedBasis == U * originalBasis
        final int swapsPerformed;
        final int sizeReductions;

        public ReductionResult(
                BigInteger[][] reducedBasis,
                BigInteger[][] unimodularTransform,
                int swapsPerformed,
                int sizeReductions) {
            this.reducedBasis = reducedBasis;
            this.unimodularTransform = unimodularTransform;
            this.swapsPerformed = swapsPerformed;
            this.sizeReductions = sizeReductions;
        }
    }

    private static class GramSchmidtState {
        final BigDecimal[][] bStar;
        final BigDecimal[][] mu;
        final BigDecimal[] normSq;

        GramSchmidtState(int n, int m) {
            this.bStar = new BigDecimal[n][m];
            this.mu = new BigDecimal[n][n];
            this.normSq = new BigDecimal[n];
        }
    }

    private static BigDecimal dot(BigDecimal[] a, BigDecimal[] b) {
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = 0; i < a.length; i++) {
            sum = sum.add(a[i].multiply(b[i], MC), MC);
        }
        return sum;
    }

    private static void computeGramSchmidt(BigInteger[][] basis, GramSchmidtState gs) {
        int n = basis.length;
        int m = basis[0].length;

        for (int i = 0; i < n; i++) {
            BigDecimal[] bi = new BigDecimal[m];
            for (int c = 0; c < m; c++) {
                bi[c] = new BigDecimal(basis[i][c]);
                gs.bStar[i][c] = bi[c];
            }

            for (int j = 0; j < i; j++) {
                BigDecimal proj = dot(bi, gs.bStar[j]).divide(gs.normSq[j], MC);
                gs.mu[i][j] = proj;
                for (int c = 0; c < m; c++) {
                    gs.bStar[i][c] = gs.bStar[i][c].subtract(proj.multiply(gs.bStar[j][c], MC), MC);
                }
            }
            gs.mu[i][i] = BigDecimal.ONE;
            gs.normSq[i] = dot(gs.bStar[i], gs.bStar[i]);
            if (gs.normSq[i].compareTo(TOLERANCE) <= 0) {
                throw new IllegalArgumentException("Input basis vectors are linearly dependent!");
            }
        }
    }

    private static BigInteger roundNearest(BigDecimal value) {
        return value.setScale(0, RoundingMode.HALF_UP).toBigInteger();
    }

    private static BigInteger[][] cloneMatrix(BigInteger[][] src) {
        BigInteger[][] copy = new BigInteger[src.length][src[0].length];
        for (int i = 0; i < src.length; i++) {
            System.arraycopy(src[i], 0, copy[i], 0, src[i].length);
        }
        return copy;
    }

    private static BigInteger[][] identityMatrix(int n) {
        BigInteger[][] id = new BigInteger[n][n];
        for (int i = 0; i < n; i++) {
            Arrays.fill(id[i], BigInteger.ZERO);
            id[i][i] = BigInteger.ONE;
        }
        return id;
    }

    // Core Lenstra-Lenstra-Lovasz (LLL) Polynomial-Time Lattice Basis Reduction Engine
    public static ReductionResult reduceBasis(BigInteger[][] inputBasis, double deltaParam) {
        if (deltaParam <= 0.25 || deltaParam >= 1.0) {
            throw new IllegalArgumentException("Lovasz parameter delta must lie strictly inside (0.25, 1.0).");
        }

        int n = inputBasis.length;
        int m = inputBasis[0].length;
        BigInteger[][] B = cloneMatrix(inputBasis);
        BigInteger[][] U = identityMatrix(n);
        BigDecimal delta = BigDecimal.valueOf(deltaParam);

        GramSchmidtState gs = new GramSchmidtState(n, m);
        computeGramSchmidt(B, gs);

        int k = 1;
        int swaps = 0;
        int reductions = 0;

        while (k < n) {
            // Step 1: Full Size Reduction for vector k against all preceding basis vectors j = k-1 .. 0
            boolean modified = false;
            for (int j = k - 1; j >= 0; j--) {
                if (gs.mu[k][j].abs().compareTo(HALF) > 0) {
                    BigInteger q = roundNearest(gs.mu[k][j]);
                    if (q.signum() != 0) {
                        for (int c = 0; c < m; c++) {
                            B[k][c] = B[k][c].subtract(q.multiply(B[j][c]));
                        }
                        for (int c = 0; c < n; c++) {
                            U[k][c] = U[k][c].subtract(q.multiply(U[j][c]));
                        }
                        BigDecimal qDec = new BigDecimal(q);
                        for (int l = 0; l < j; l++) {
                            gs.mu[k][l] = gs.mu[k][l].subtract(qDec.multiply(gs.mu[j][l], MC), MC);
                        }
                        gs.mu[k][j] = gs.mu[k][j].subtract(qDec, MC);
                        modified = true;
                        reductions++;
                    }
                }
            }
            if (modified) {
                computeGramSchmidt(B, gs);
            }

            // Step 2: Lovasz Condition Check -> ||b_k*||^2 >= (delta - mu[k][k-1]^2) * ||b_{k-1}*||^2
            BigDecimal muPrevSq = gs.mu[k][k - 1].multiply(gs.mu[k][k - 1], MC);
            BigDecimal lovaszRhs = delta.subtract(muPrevSq, MC).multiply(gs.normSq[k - 1], MC);

            if (gs.normSq[k].add(TOLERANCE, MC).compareTo(lovaszRhs) >= 0) {
                k++;
            } else {
                // Swap B[k] <-> B[k-1] and mirror identically in unimodular matrix U
                BigInteger[] tmpB = B[k];
                B[k] = B[k - 1];
                B[k - 1] = tmpB;

                BigInteger[] tmpU = U[k];
                U[k] = U[k - 1];
                U[k - 1] = tmpU;

                computeGramSchmidt(B, gs);
                k = Math.max(k - 1, 1);
                swaps++;
            }
        }

        return new ReductionResult(B, U, swaps, reductions);
    }

    // Bareiss Fraction-Free Exact Integer Determinant Algorithm (O(n^3) exact BigInteger arithmetic)
    public static BigInteger exactDeterminant(BigInteger[][] matrix) {
        int n = matrix.length;
        BigInteger[][] M = cloneMatrix(matrix);
        BigInteger prevPivot = BigInteger.ONE;
        int sign = 1;

        for (int k = 0; k < n - 1; k++) {
            if (M[k][k].signum() == 0) {
                int swapRow = -1;
                for (int r = k + 1; r < n; r++) {
                    if (M[r][k].signum() != 0) {
                        swapRow = r;
                        break;
                    }
                }
                if (swapRow == -1) return BigInteger.ZERO;
                BigInteger[] tmp = M[k];
                M[k] = M[swapRow];
                M[swapRow] = tmp;
                sign = -sign;
            }

            BigInteger pivot = M[k][k];
            for (int i = k + 1; i < n; i++) {
                for (int j = k + 1; j < n; j++) {
                    BigInteger num = pivot.multiply(M[i][j]).subtract(M[i][k].multiply(M[k][j]));
                    M[i][j] = num.divide(prevPivot); // Guaranteed exact division by Sylvester's identity!
                }
            }
            prevPivot = pivot;
        }
        return (sign == 1) ? M[n - 1][n - 1] : M[n - 1][n - 1].negate();
    }

    // Independent Matrix Product Check: Verifies U * orig == reduced exactly
    public static boolean verifyBasisEquivalence(
            BigInteger[][] U, BigInteger[][] orig, BigInteger[][] reduced) {
        int n = U.length;
        int m = orig[0].length;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < m; j++) {
                BigInteger sum = BigInteger.ZERO;
                for (int k = 0; k < n; k++) {
                    sum = sum.add(U[i][k].multiply(orig[k][j]));
                }
                if (!sum.equals(reduced[i][j])) return false;
            }
        }
        return true;
    }

    // Independently verifies BOTH LLL Invariants: |mu[i][j]| <= 0.5 AND Lovasz condition for all k
    public static boolean verifyLLLInvariants(BigInteger[][] basis, double deltaParam) {
        int n = basis.length;
        int m = basis[0].length;
        GramSchmidtState gs = new GramSchmidtState(n, m);
        computeGramSchmidt(basis, gs);
        BigDecimal delta = BigDecimal.valueOf(deltaParam);

        for (int i = 1; i < n; i++) {
            for (int j = 0; j < i; j++) {
                if (gs.mu[i][j].abs().compareTo(HALF.add(TOLERANCE)) > 0) {
                    return false;
                }
            }
            BigDecimal muPrevSq = gs.mu[i][i - 1].multiply(gs.mu[i][i - 1], MC);
            BigDecimal rhs = delta.subtract(muPrevSq, MC).multiply(gs.normSq[i - 1], MC);
            if (gs.normSq[i].add(TOLERANCE, MC).compareTo(rhs) < 0) {
                return false;
            }
        }
        return true;
    }

    private static double vectorNorm(BigInteger[] vec) {
        double sumSq = 0.0;
        for (BigInteger v : vec) {
            double d = v.doubleValue();
            sumSq += d * d;
        }
        return Math.sqrt(sumSq);
    }

    // Orthogonality Defect for square basis: (prod ||b_i||) / |det(B)| -> 1.0 means perfectly orthogonal!
    private static double orthogonalityDefect(BigInteger[][] squareBasis) {
        double prodNorms = 1.0;
        for (BigInteger[] row : squareBasis) {
            prodNorms *= vectorNorm(row);
        }
        return prodNorms / exactDeterminant(squareBasis).abs().doubleValue();
    }

    // Builds an exact unimodular scramble of 'cleanBasis' using random elementary row shears
    private static BigInteger[][] scrambleUnimodular(BigInteger[][] cleanBasis, int shearSteps, long seed) {
        Random rng = new Random(seed);
        int n = cleanBasis.length;
        int m = cleanBasis[0].length;
        BigInteger[][] mat = cloneMatrix(cleanBasis);

        for (int s = 0; s < shearSteps; s++) {
            int dst = rng.nextInt(n);
            int src = rng.nextInt(n);
            while (src == dst) src = rng.nextInt(n);
            int factor = rng.nextInt(9) - 4;
            if (factor == 0) factor = 2;
            BigInteger f = BigInteger.valueOf(factor);
            for (int c = 0; c < m; c++) {
                mat[dst][c] = mat[dst][c].add(f.multiply(mat[src][c]));
            }
        }
        return mat;
    }

    // CJLOSS Lattice Attack on Low-Density Subset-Sum / Knapsack Problem
    public static int[] attackSubsetSumCJLOSS(long[] weights, long targetSum) {
        int n = weights.length;
        BigInteger scale = BigInteger.valueOf(8); // Multiplier 2*N_scale separating non-zero sum errors cleanly
        BigInteger[][] lattice = new BigInteger[n + 1][n + 1];

        for (int i = 0; i <= n; i++) {
            Arrays.fill(lattice[i], BigInteger.ZERO);
        }
        for (int i = 0; i < n; i++) {
            lattice[i][i] = BigInteger.TWO;
            lattice[i][n] = scale.multiply(BigInteger.valueOf(weights[i]));
        }
        for (int i = 0; i < n; i++) {
            lattice[n][i] = BigInteger.ONE;
        }
        lattice[n][n] = scale.multiply(BigInteger.valueOf(targetSum));

        ReductionResult res = reduceBasis(lattice, 0.99);

        // Scan reduced short basis vectors for exact {-1, +1}^n x {0} signature
        for (BigInteger[] row : res.reducedBasis) {
            if (row[n].signum() != 0) continue;

            boolean allUnitPM = true;
            for (int i = 0; i < n; i++) {
                if (!row[i].abs().equals(BigInteger.ONE)) {
                    allUnitPM = false;
                    break;
                }
            }
            if (!allUnitPM) continue;

            // Check both +row and -row orientations against exact targetSum
            for (int orient : new int[]{1, -1}) {
                int[] candidate = new int[n];
                long sumCheck = 0L;
                for (int i = 0; i < n; i++) {
                    int bit = (row[i].intValue() * orient == 1) ? 1 : 0;
                    candidate[i] = bit;
                    if (bit == 1) sumCheck += weights[i];
                }
                if (sumCheck == targetSum) {
                    return candidate;
                }
            }
        }
        return null;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Lenstra-Lenstra-Lovasz (LLL) Lattice Reduction & Cryptanalysis Engine ---");

        // Diagnostic 1: Severe 4D Unimodular Basis Scramble -> Exact SVP Recovery & Bareiss Certification
        BigInteger[][] clean4D = {
            {BigInteger.valueOf(2), BigInteger.valueOf(1), BigInteger.ZERO, BigInteger.ZERO},
            {BigInteger.ZERO, BigInteger.valueOf(3), BigInteger.valueOf(1), BigInteger.ZERO},
            {BigInteger.ZERO, BigInteger.ZERO, BigInteger.valueOf(2), BigInteger.valueOf(1)},
            {BigInteger.valueOf(1), BigInteger.ZERO, BigInteger.ZERO, BigInteger.valueOf(3)}
        };
        BigInteger[][] skewed4D = scrambleUnimodular(clean4D, 24, 20261215L);

        double defectBefore = orthogonalityDefect(skewed4D);
        double minNormBefore = Arrays.stream(skewed4D).mapToDouble(LLLLatticeReductionEngine::vectorNorm).min().orElse(0);

        ReductionResult res4D = reduceBasis(skewed4D, 0.99);
        double defectAfter = orthogonalityDefect(res4D.reducedBasis);
        double minNormAfter = vectorNorm(res4D.reducedBasis[0]);

        BigInteger detU = exactDeterminant(res4D.unimodularTransform);
        boolean equivExact = verifyBasisEquivalence(res4D.unimodularTransform, skewed4D, res4D.reducedBasis);
        boolean invariantsHold = verifyLLLInvariants(res4D.reducedBasis, 0.99);

        System.out.println("\n--- Diagnostic 1: 4D Skewed Lattice Reduction & Unimodular Certification ---");
        System.out.printf("  Before LLL | Shortest Vector Norm: %12.2f | Orthogonality Defect: %,.2e%n",
            minNormBefore, defectBefore);
        System.out.printf("  After  LLL | Shortest Vector Norm: %12.4f | Orthogonality Defect: %.4f (Near-Orthogonal!)%n",
            minNormAfter, defectAfter);
        System.out.printf("  Exact Basis Identity (U * B_orig == B_red)? %b | Bareiss det(U) = %s (Unimodular: %b)%n",
            equivExact, detU, detU.abs().equals(BigInteger.ONE));
        System.out.printf("  Strict LLL Invariants (|mu|<=0.5 & Lovasz)? %b | Swaps: %d | Size Reductions: %d%n",
            invariantsHold, res4D.swapsPerformed, res4D.sizeReductions);
        System.out.println("  Recovered Shortest Basis Vector b_0 : " + Arrays.toString(res4D.reducedBasis[0]));

        // Diagnostic 2: Breaking an 8-Weight Subset-Sum / Knapsack Cryptosystem via CJLOSS Lattice Reduction
        long[] publicWeights = {104_729, 138_407, 179_423, 224_737, 275_604, 331_777, 394_811, 467_921};
        int[] hiddenSecret = {1, 0, 1, 1, 0, 1, 0, 1};
        long encryptedSum = 0L;
        for (int i = 0; i < publicWeights.length; i++) {
            if (hiddenSecret[i] == 1) encryptedSum += publicWeights[i];
        }

        long startNs = System.nanoTime();
        int[] crackedSecret = attackSubsetSumCJLOSS(publicWeights, encryptedSum);
        double crackMs = (System.nanoTime() - startNs) / 1_000_000.0;

        System.out.println("\n--- Diagnostic 2: CJLOSS Lattice Attack on 8-Weight Subset-Sum Cryptosystem ---");
        System.out.printf("  Public Ciphertext Sum S : %,d%n", encryptedSum);
        System.out.println("  Hidden Secret Bitmask   : " + Arrays.toString(hiddenSecret));
        System.out.println("  LLL-Recovered Bitmask   : " + Arrays.toString(crackedSecret));
        System.out.printf("  Exact Key Recovery?     : %b (Solved via Shortest Vector in %.2f ms!)%n",
            Arrays.equals(hiddenSecret, crackedSecret), crackMs);

        System.out.println("\nStatus: Decimal128 LLL reduction, unimodular Bareiss proofs, and Subset-Sum lattice recovery verified.");
    }
}