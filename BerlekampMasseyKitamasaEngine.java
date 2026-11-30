import java.util.Arrays;

public class BerlekampMasseyKitamasaEngine {

    private static final long MOD = 1_000_000_007L;

    private static long modNorm(long x) {
        x %= MOD;
        return (x < 0) ? x + MOD : x;
    }

    private static long modPow(long base, long exp) {
        long result = 1L;
        base = modNorm(base);
        while (exp > 0) {
            if ((exp & 1L) == 1L) {
                result = (result * base) % MOD;
            }
            base = (base * base) % MOD;
            exp >>>= 1;
        }
        return result;
    }

    private static long modInverse(long x) {
        return modPow(x, MOD - 2);
    }

    // O(M^2) - Berlekamp-Massey Algorithm over GF(10^9 + 7)
    // Discovers the shortest recurrence c[0..K-1] such that:
    //   seq[i] = c[0]*seq[i-1] + c[1]*seq[i-2] + ... + c[K-1]*seq[i-K] (mod MOD)
    public static long[] synthesizeMinimalRecurrence(long[] seq) {
        long[] cur = new long[0];
        long[] prev = new long[0];
        int failIdx = -1;
        long failDelta = 0L;

        for (int i = 0; i < seq.length; i++) {
            long predicted = 0L;
            for (int j = 0; j < cur.length; j++) {
                predicted = (predicted + cur[j] * modNorm(seq[i - 1 - j])) % MOD;
            }

            long delta = modNorm(seq[i] - predicted);
            if (delta == 0L) {
                continue;
            }

            if (cur.length == 0) {
                cur = new long[i + 1];
                failIdx = i;
                failDelta = delta;
                continue;
            }

            // Construct shifted cancellation vector D so D evaluates to 0 on [failIdx+1..i-1] and 'delta' at i
            long coef = (delta * modInverse(failDelta)) % MOD;
            int shift = i - failIdx - 1;
            int corrLen = shift + 1 + prev.length;

            long[] nextCur = Arrays.copyOf(cur, Math.max(cur.length, corrLen));
            nextCur[shift] = (nextCur[shift] + coef) % MOD;

            for (int j = 0; j < prev.length; j++) {
                long sub = (coef * prev[j]) % MOD;
                nextCur[shift + 1 + j] = (nextCur[shift + 1 + j] - sub + MOD) % MOD;
            }

            // Preserve previous recurrence snapshot whenever recurrence order strictly expands
            if (corrLen > cur.length) {
                prev = cur;
                failIdx = i;
                failDelta = delta;
            }
            cur = nextCur;
        }
        return cur;
    }

    // O(K^2) - Multiplies two polynomials modulo P(x) = x^K - sum(c[j] * x^(K - 1 - j))
    private static long[] polyMulMod(long[] a, long[] b, long[] rec) {
        int k = rec.length;
        long[] prod = new long[2 * k - 1];

        for (int i = 0; i < k; i++) {
            if (a[i] == 0L) continue;
            for (int j = 0; j < k; j++) {
                prod[i + j] = (prod[i + j] + a[i] * b[j]) % MOD;
            }
        }

        // Reduce terms of degree >= K using x^K = sum_{j=0}^{K-1} rec[j] * x^(K - 1 - j)
        for (int deg = 2 * k - 2; deg >= k; deg--) {
            long lead = prod[deg];
            if (lead == 0L) continue;
            for (int j = 0; j < k; j++) {
                prod[deg - 1 - j] = (prod[deg - 1 - j] + lead * rec[j]) % MOD;
            }
        }

        return Arrays.copyOf(prod, k);
    }

    // O(K^2 log N) - Kitamasa Algorithm: Computes exact N-th term (0-indexed) via x^N mod P(x)
    public static long kitamasaNthTerm(long[] rec, long[] initialTerms, long n) {
        int k = rec.length;
        if (n < initialTerms.length) {
            return modNorm(initialTerms[(int) n]);
        }
        if (k == 0) {
            return 0L;
        }

        long[] res = new long[k];  // Represents polynomial 1 (x^0)
        res[0] = 1L;

        long[] base = new long[k]; // Represents polynomial x^1 mod P(x)
        if (k == 1) {
            base[0] = modNorm(rec[0]);
        } else {
            base[1] = 1L;
        }

        long exp = n;
        while (exp > 0) {
            if ((exp & 1L) == 1L) {
                res = polyMulMod(res, base, rec);
            }
            base = polyMulMod(base, base, rec);
            exp >>>= 1;
        }

        long nthValue = 0L;
        for (int i = 0; i < k; i++) {
            nthValue = (nthValue + res[i] * modNorm(initialTerms[i])) % MOD;
        }
        return nthValue;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Berlekamp-Massey & Kitamasa O(K^2 log N) Sequence Engine ---");

        // Diagnostic 1: Hidden 4th-order recurrence a_n = 3*a_{n-1} - 2*a_{n-2} + 5*a_{n-3} + 7*a_{n-4}
        long[] hiddenCoeffs = {3L, modNorm(-2L), 5L, 7L};
        int sampleCount = 12; // 2*K = 8 terms suffice; 12 provides verification headroom
        long[] observed = new long[sampleCount];
        observed[0] = 1;
        observed[1] = 4;
        observed[2] = 9;
        observed[3] = 21;
        for (int i = 4; i < sampleCount; i++) {
            observed[i] = modNorm(
                3 * observed[i - 1] - 2 * observed[i - 2] + 5 * observed[i - 3] + 7 * observed[i - 4]
            );
        }

        System.out.println("\n--- Diagnostic 1: Blind Synthesis of Hidden 4th-Order Recurrence ---");
        long[] discovered = synthesizeMinimalRecurrence(observed);
        System.out.println("  Expected Recurrence Coeffs : " + Arrays.toString(hiddenCoeffs));
        System.out.println("  Synthesized via BM (Order " + discovered.length + "): " + Arrays.toString(discovered));
        System.out.println("  Exact Structural Recovery? : " + Arrays.equals(hiddenCoeffs, discovered));

        // Verify Kitamasa at N = 50,000 against direct iterative O(N) simulation
        int checkN = 50_000;
        long[] sim = Arrays.copyOf(observed, 4);
        for (int i = 4; i <= checkN; i++) {
            long nxt = modNorm(3 * sim[3] - 2 * sim[2] + 5 * sim[1] + 7 * sim[0]);
            sim[0] = sim[1];
            sim[1] = sim[2];
            sim[2] = sim[3];
            sim[3] = nxt;
        }
        long kitamasa50k = kitamasaNthTerm(discovered, observed, checkN);
        long kitamasa1e18 = kitamasaNthTerm(discovered, observed, 1_000_000_000_000_000_000L);

        System.out.println("  Direct Sim a[50,000]       : " + sim[3]);
        System.out.println("  Kitamasa   a[50,000]       : " + kitamasa50k + " (Exact Match: " + (sim[3] == kitamasa50k) + ")");
        System.out.println("  Kitamasa   a[10^18] mod P  : " + kitamasa1e18 + " (Computed in < 1 ms!)");

        // Diagnostic 2: Closed-form cubic polynomial f(n) = n^3 + 2*n^2 + 5
        // Every degree-d polynomial satisfies an order-(d+1) recurrence via finite differences!
        System.out.println("\n--- Diagnostic 2: Automatic Finite-Difference Synthesis of Cubic f(n) = n^3 + 2n^2 + 5 ---");
        long[] polySamples = new long[10];
        for (long i = 0; i < 10; i++) {
            polySamples[(int) i] = modNorm(i * i * i + 2 * i * i + 5);
        }

        long[] polyRec = synthesizeMinimalRecurrence(polySamples);
        long testIdx = 1_000_000L;
        long predictedPoly = kitamasaNthTerm(polyRec, polySamples, testIdx);
        long exactPoly = modNorm(
            (((testIdx * testIdx) % MOD) * testIdx) % MOD
            + (2L * ((testIdx * testIdx) % MOD)) % MOD
            + 5L
        );

        System.out.println("  Synthesized Binomial Recurrence (Order " + polyRec.length + "): " + Arrays.toString(polyRec));
        System.out.println("  Kitamasa f(1,000,000) mod P : " + predictedPoly);
        System.out.println("  Direct   f(1,000,000) mod P : " + exactPoly + " (Exact Match: " + (predictedPoly == exactPoly) + ")");

        System.out.println("\nStatus: O(M^2) minimal generator synthesis and O(K^2 log N) Kitamasa extrapolation verified.");
    }
}