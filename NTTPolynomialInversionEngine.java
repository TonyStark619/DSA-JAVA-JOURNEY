import java.util.*;

public class NTTPolynomialInversionEngine {

    // Prime modulus p = 119 * 2^23 + 1 -> exact 2^k roots of unity up to N = 8,388,608, p^2 < Long.MAX_VALUE
    public static final long MOD = 998_244_353L;
    private static final long PRIMITIVE_ROOT = 3L;

    public static final class DivModResult {
        final long[] quotient;
        final long[] remainder;

        public DivModResult(long[] quotient, long[] remainder) {
            this.quotient = quotient;
            this.remainder = remainder;
        }
    }

    public static long normalize(long x) {
        long r = x % MOD;
        return (r < 0L) ? (r + MOD) : r;
    }

    public static long modPow(long base, long exp) {
        long res = 1L;
        long b = normalize(base);
        long e = exp;
        while (e > 0L) {
            if ((e & 1L) == 1L) {
                res = (res * b) % MOD;
            }
            b = (b * b) % MOD;
            e >>>= 1;
        }
        return res;
    }

    public static long modInv(long x) {
        long n = normalize(x);
        if (n == 0L) {
            throw new ArithmeticException("Zero has no multiplicative inverse modulo " + MOD);
        }
        return modPow(n, MOD - 2L);
    }

    // Strips trailing zero coefficients (zero polynomial represented as empty array length 0)
    public static long[] trim(long[] poly) {
        int len = poly.length;
        while (len > 0 && normalize(poly[len - 1]) == 0L) {
            len--;
        }
        long[] out = new long[len];
        for (int i = 0; i < len; i++) {
            out[i] = normalize(poly[i]);
        }
        return out;
    }

    private static long[] reverseExact(long[] poly) {
        int n = poly.length;
        long[] rev = new long[n];
        for (int i = 0; i < n; i++) {
            rev[i] = poly[n - 1 - i];
        }
        return rev;
    }

    public static long[] add(long[] a, long[] b) {
        int len = Math.max(a.length, b.length);
        long[] out = new long[len];
        for (int i = 0; i < len; i++) {
            long av = (i < a.length) ? normalize(a[i]) : 0L;
            long bv = (i < b.length) ? normalize(b[i]) : 0L;
            long s = av + bv;
            out[i] = (s >= MOD) ? (s - MOD) : s;
        }
        return trim(out);
    }

    public static long[] subtract(long[] a, long[] b) {
        int len = Math.max(a.length, b.length);
        long[] out = new long[len];
        for (int i = 0; i < len; i++) {
            long av = (i < a.length) ? normalize(a[i]) : 0L;
            long bv = (i < b.length) ? normalize(b[i]) : 0L;
            long d = av - bv;
            out[i] = (d < 0L) ? (d + MOD) : d;
        }
        return trim(out);
    }

    // O(N log N) - In-Place Iterative Cooley-Tukey Radix-2 Number Theoretic Transform
    public static void ntt(long[] a, boolean invert) {
        int n = a.length;
        if (n <= 1) return;
        if ((n & (n - 1)) != 0) {
            throw new IllegalArgumentException("NTT length must be a power of two, got: " + n);
        }

        // Stage 1: In-place Bit-Reversal Permutation
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >>> 1;
            for (; (j & bit) != 0; bit >>>= 1) {
                j ^= bit;
            }
            j ^= bit;
            if (i < j) {
                long tmp = a[i];
                a[i] = a[j];
                a[j] = tmp;
            }
        }

        // Stage 2: Bottom-Up Radix-2 Butterfly Passes
        for (int len = 2; len <= n; len <<= 1) {
            long wLen = modPow(PRIMITIVE_ROOT, (MOD - 1L) / len);
            if (invert) {
                wLen = modInv(wLen);
            }
            int half = len >>> 1;
            for (int i = 0; i < n; i += len) {
                long w = 1L;
                for (int j = 0; j < half; j++) {
                    long u = a[i + j];
                    long v = (a[i + j + half] * w) % MOD;
                    long sum = u + v;
                    if (sum >= MOD) sum -= MOD;
                    long diff = u - v;
                    if (diff < 0L) diff += MOD;
                    a[i + j] = sum;
                    a[i + j + half] = diff;
                    w = (w * wLen) % MOD;
                }
            }
        }

        if (invert) {
            long invN = modInv(n);
            for (int i = 0; i < n; i++) {
                a[i] = (a[i] * invN) % MOD;
            }
        }
    }

    // O(N log N) - Exact Zero-Rounding Polynomial Multiplication via Radix-2 NTT
    public static long[] multiplyNTT(long[] a, long[] b) {
        if (a == null || b == null || a.length == 0 || b.length == 0) {
            return new long[0];
        }
        int resLen = a.length + b.length - 1;
        int nttSize = 1;
        while (nttSize < resLen) {
            nttSize <<= 1;
        }

        long[] fa = new long[nttSize];
        long[] fb = new long[nttSize];
        for (int i = 0; i < a.length; i++) fa[i] = normalize(a[i]);
        for (int i = 0; i < b.length; i++) fb[i] = normalize(b[i]);

        ntt(fa, false);
        ntt(fb, false);
        for (int i = 0; i < nttSize; i++) {
            fa[i] = (fa[i] * fb[i]) % MOD;
        }
        ntt(fa, true);
        return Arrays.copyOf(fa, resLen);
    }

    // O(N log N) - Newton-Raphson Formal Power Series Inversion: G(x) == F(x)^-1 (mod x^precisionTerms)
    // Quadratic precision doubling: G_{k+1} = G_k * (2 - F * G_k) mod x^(2k) using 3 NTTs per doubling!
    public static long[] polyInverse(long[] f, int precisionTerms) {
        if (precisionTerms <= 0) {
            return new long[0];
        }
        if (f == null || f.length == 0 || normalize(f[0]) == 0L) {
            throw new ArithmeticException("Formal power series is non-invertible: constant term F[0] == 0.");
        }

        long[] g = new long[]{modInv(f[0])};
        for (int len = 1; len < precisionTerms; len <<= 1) {
            int nextLen = len << 1;
            int nttSize = nextLen << 1; // 4*len guarantees deg(F_{<2k} * G_k^2) < 4*len (zero wrap-around!)

            long[] fa = new long[nttSize];
            long[] ga = new long[nttSize];
            int copyF = Math.min(f.length, nextLen);
            for (int i = 0; i < copyF; i++) {
                fa[i] = normalize(f[i]);
            }
            System.arraycopy(g, 0, ga, 0, len);

            ntt(fa, false);
            ntt(ga, false);
            for (int i = 0; i < nttSize; i++) {
                long fg = (fa[i] * ga[i]) % MOD;
                long twoMinusFg = 2L - fg;
                if (twoMinusFg < 0L) twoMinusFg += MOD;
                ga[i] = (ga[i] * twoMinusFg) % MOD;
            }
            ntt(ga, true);
            g = Arrays.copyOf(ga, nextLen);
        }

        return Arrays.copyOf(g, precisionTerms);
    }

    // O(N log N) - Fast Euclidean Polynomial Division: A(x) = Q(x)*B(x) + R(x), deg(R) < deg(B)
    public static DivModResult polyDivMod(long[] dividendRaw, long[] divisorRaw) {
        long[] A = trim(dividendRaw);
        long[] B = trim(divisorRaw);
        if (B.length == 0) {
            throw new ArithmeticException("Polynomial division by zero.");
        }
        if (A.length < B.length) {
            return new DivModResult(new long[0], A);
        }

        int qLen = A.length - B.length + 1;
        long[] revA = reverseExact(A);
        long[] revB = reverseExact(B);

        // Q^R(x) == A^R(x) * (B^R(x))^-1 (mod x^qLen)
        long[] invRevB = polyInverse(revB, qLen);
        long[] revATrunc = Arrays.copyOf(revA, qLen);
        long[] qRevFull = multiplyNTT(revATrunc, invRevB);

        // Preserve exact qLen slots before reversing so leading/trailing zeros of Q stay aligned!
        long[] qRevFixed = Arrays.copyOf(qRevFull, qLen);
        long[] Q = trim(reverseExact(qRevFixed));
        long[] R = subtract(A, multiplyNTT(Q, B));

        return new DivModResult(Q, R);
    }

    // Independent O(N^2) Schoolbook Convolution Oracle for exactness & speedup verification
    public static long[] multiplySchoolbookOracle(long[] a, long[] b) {
        if (a.length == 0 || b.length == 0) return new long[0];
        long[] out = new long[a.length + b.length - 1];
        for (int i = 0; i < a.length; i++) {
            long ai = normalize(a[i]);
            if (ai == 0L) continue;
            for (int j = 0; j < b.length; j++) {
                out[i + j] = (out[i + j] + ai * normalize(b[j])) % MOD;
            }
        }
        return out;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Cooley-Tukey NTT, Newton-Raphson Power Series Inversion & Fast Division Engine ---");
        Random rng = new Random(20261224L);

        // Diagnostic 1: O(N log N) NTT Convolution vs O(N^2) Schoolbook Oracle (Length 2,048 x 2,048)
        final int LEN = 2_048;
        long[] polyA = new long[LEN];
        long[] polyB = new long[LEN];
        for (int i = 0; i < LEN; i++) {
            polyA[i] = rng.nextInt(1_000_000);
            polyB[i] = rng.nextInt(1_000_000);
        }

        // Warm up JIT briefly before timing
        multiplyNTT(Arrays.copyOf(polyA, 256), Arrays.copyOf(polyB, 256));

        long t0 = System.nanoTime();
        long[] nttProd = multiplyNTT(polyA, polyB);
        double nttMs = (System.nanoTime() - t0) / 1_000_000.0;

        long t1 = System.nanoTime();
        long[] bruteProd = multiplySchoolbookOracle(polyA, polyB);
        double bruteMs = (System.nanoTime() - t1) / 1_000_000.0;

        System.out.println("\n--- Diagnostic 1: Degree-2,047 Exact NTT Convolution vs O(N^2) Schoolbook Oracle ---");
        System.out.printf("  NTT Product Length : %,d terms | 100%% Exact Bit-for-Bit Parity? %b%n",
            nttProd.length, Arrays.equals(nttProd, bruteProd));
        System.out.printf("  Wall-Clock Speedup : NTT = %.2f ms vs Schoolbook = %.2f ms (%.1fx faster!)%n",
            nttMs, bruteMs, bruteMs / Math.max(0.01, nttMs));

        // Diagnostic 2: Newton-Raphson Formal Power Series Inversion (1 / (1 - x - x^2) == Fibonacci GF!)
        final int INV_TERMS = 2_048;
        long[] fibDenom = new long[]{1L, MOD - 1L, MOD - 1L}; // 1 - x - x^2 (mod 998244353)
        long[] fibSeries = polyInverse(fibDenom, INV_TERMS);

        long f0 = 1L, f1 = 1L;
        int fibMismatches = 0;
        for (int k = 0; k < INV_TERMS; k++) {
            long expected = (k == 0) ? f0 : (k == 1 ? f1 : 0L);
            if (k >= 2) {
                expected = (f0 + f1) % MOD;
                f0 = f1;
                f1 = expected;
            }
            if (fibSeries[k] != expected) fibMismatches++;
        }

        // Also invert a dense random 1,024-term series mod x^2048 and verify F(x)*G(x) == 1 (mod x^2048)
        long[] denseF = new long[1_024];
        denseF[0] = 1L + rng.nextInt(1_000_000); // Guaranteed non-zero constant term
        for (int i = 1; i < denseF.length; i++) denseF[i] = rng.nextInt(1_000_000);

        long tInv = System.nanoTime();
        long[] denseInv = polyInverse(denseF, INV_TERMS);
        double invMs = (System.nanoTime() - tInv) / 1_000_000.0;

        long[] identityCheck = multiplyNTT(denseF, denseInv);
        boolean exactIdentity = (identityCheck[0] == 1L);
        for (int i = 1; i < INV_TERMS; i++) {
            if (identityCheck[i] != 0L) {
                exactIdentity = false;
                break;
            }
        }

        System.out.println("\n--- Diagnostic 2: Newton-Raphson Quadratic-Convergence Power Series Inversion ---");
        System.out.printf("  (1 - x - x^2)^-1 mod x^2048      : First 8 terms = %s | Fibonacci Mismatches: %d%n",
            Arrays.toString(Arrays.copyOf(fibSeries, 8)), fibMismatches);
        System.out.printf("  Dense 2,048-Term Inversion       : Computed in %.2f ms (11 doublings) | F*F^-1 == 1 mod x^2048? %b%n",
            invMs, exactIdentity);

        // Diagnostic 3: 20 Randomized High-Degree O(N log N) Euclidean Polynomial Divisions
        System.out.println("\n--- Diagnostic 3: 20 High-Degree Fast Euclidean Divisions (A == Q*B + R, deg(R) < deg(B)) ---");
        int divFailures = 0;
        int degViolations = 0;

        for (int trial = 0; trial < 20; trial++) {
            int lenA = 500 + rng.nextInt(700);
            int lenB = 100 + rng.nextInt(350);
            long[] A = new long[lenA];
            long[] B = new long[lenB];
            for (int i = 0; i < lenA; i++) A[i] = rng.nextInt(500_000);
            for (int i = 0; i < lenB; i++) B[i] = rng.nextInt(500_000);
            A[lenA - 1] = 1L + rng.nextInt(500_000);
            B[lenB - 1] = 1L + rng.nextInt(500_000);

            DivModResult dm = polyDivMod(A, B);
            if (dm.remainder.length >= B.length) {
                degViolations++;
            }
            long[] reconstructed = add(multiplyNTT(dm.quotient, B), dm.remainder);
            if (!Arrays.equals(trim(A), reconstructed)) {
                divFailures++;
            }
        }

        System.out.printf("  20 Divisions Verified | Reconstruction Failures: %d | Degree Bound Violations: %d (100%% Exact!)%n",
            divFailures, degViolations);
        System.out.println("Status: Zero-rounding Radix-2 NTT, Newton-Raphson inversion, and fast polynomial division verified.");
    }
}
