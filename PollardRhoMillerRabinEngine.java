import java.util.*;

public class PollardRhoMillerRabinEngine {

    // Sinclair (2011) deterministic witness set: 100% exact primality for ALL integers < 2^64
    private static final long[] DETERMINISTIC_64BIT_BASES = {
        2L, 325L, 9375L, 28178L, 450775L, 9780504L, 1795265022L
    };

    private static final long[] SMALL_PRIMES = {
        2L, 3L, 5L, 7L, 11L, 13L, 17L, 19L, 23L, 29L, 31L, 37L
    };

    private final Random rng;

    public PollardRhoMillerRabinEngine(long seed) {
        this.rng = new Random(seed);
    }

    // Overflow-safe (a + b) % mod for all 0 <= a, b < mod <= Long.MAX_VALUE
    private static long addMod(long a, long b, long mod) {
        return (a >= mod - b) ? (a - (mod - b)) : (a + b);
    }

    // Overflow-safe (a * b) % mod for all 63-bit positive longs (with fast path below sqrt(Long.MAX_VALUE))
    private static long mulMod(long a, long b, long mod) {
        a %= mod;
        if (a < 0) a += mod;
        b %= mod;
        if (b < 0) b += mod;

        if (mod <= 3_037_000_499L) {
            return (a * b) % mod;
        }

        long result = 0L;
        while (b > 0L) {
            if ((b & 1L) == 1L) {
                result = addMod(result, a, mod);
            }
            a = addMod(a, a, mod);
            b >>>= 1;
        }
        return result;
    }

    // O(log exp) - Overflow-safe Modular Exponentiation
    private static long powMod(long base, long exp, long mod) {
        long result = 1L;
        base %= mod;
        while (exp > 0L) {
            if ((exp & 1L) == 1L) {
                result = mulMod(result, base, mod);
            }
            base = mulMod(base, base, mod);
            exp >>>= 1;
        }
        return result;
    }

    private static long gcd(long a, long b) {
        while (b != 0L) {
            long t = a % b;
            a = b;
            b = t;
        }
        return a;
    }

    // Deterministic O(k * log^2 N) Primality Test for every 63-bit signed positive integer
    public static boolean isPrime(long n) {
        if (n < 2L) return false;
        for (long p : SMALL_PRIMES) {
            if (n == p) return true;
            if (n % p == 0L) return false;
        }

        // Factor out powers of 2: n - 1 = d * 2^s
        long d = n - 1L;
        int s = Long.numberOfTrailingZeros(d);
        d >>>= s;

        for (long base : DETERMINISTIC_64BIT_BASES) {
            long a = base % n;
            if (a == 0L) continue;

            long x = powMod(a, d, n);
            if (x == 1L || x == n - 1L) continue;

            boolean passedWitness = false;
            for (int r = 1; r < s; r++) {
                x = mulMod(x, x, n);
                if (x == n - 1L) {
                    passedWitness = true;
                    break;
                }
            }
            if (!passedWitness) {
                return false;
            }
        }
        return true;
    }

    private static long polyStep(long x, long c, long n) {
        return addMod(mulMod(x, x, n), c, n);
    }

    // Expected O(N^(1/4)) - Richard Brent's Cycle Detection + Batched GCD (m = 128)
    private long findNonTrivialFactorBrent(long n) {
        if ((n & 1L) == 0L) return 2L;
        if (n % 3L == 0L) return 3L;

        while (true) {
            long c = 1L + ((rng.nextLong() & Long.MAX_VALUE) % (n - 1L));
            long y = 1L + ((rng.nextLong() & Long.MAX_VALUE) % (n - 1L));
            long batchSize = 128L;
            long g = 1L;
            long r = 1L;
            long q = 1L;
            long x = y;
            long checkpointY = y;

            while (g == 1L) {
                x = y;
                for (long i = 0L; i < r; i++) {
                    y = polyStep(y, c, n);
                }

                long k = 0L;
                while (k < r && g == 1L) {
                    checkpointY = y;
                    long limit = Math.min(batchSize, r - k);
                    for (long i = 0L; i < limit; i++) {
                        y = polyStep(y, c, n);
                        long diff = (x > y) ? (x - y) : (y - x);
                        q = mulMod(q, diff, n);
                    }
                    g = gcd(q, n);
                    k += batchSize;
                }
                r <<= 1;
            }

            // If batched product hit g == n, step individually from saved checkpointY to isolate exact factor
            if (g == n) {
                do {
                    checkpointY = polyStep(checkpointY, c, n);
                    long diff = (x > checkpointY) ? (x - checkpointY) : (checkpointY - x);
                    g = gcd(diff, n);
                } while (g == 1L);
            }

            if (g != n) {
                return g;
            }
        }
    }

    // Complete Prime Factorization returned in ascending sorted order
    public List<Long> factorize(long n) {
        if (n < 2L) {
            return Collections.emptyList();
        }
        List<Long> factors = new ArrayList<>();
        factorRecursive(n, factors);
        Collections.sort(factors);
        return factors;
    }

    private void factorRecursive(long n, List<Long> out) {
        if (n == 1L) return;
        if (isPrime(n)) {
            out.add(n);
            return;
        }
        long divisor = findNonTrivialFactorBrent(n);
        factorRecursive(divisor, out);
        factorRecursive(n / divisor, out);
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Deterministic Miller-Rabin & Brent Pollard-Rho Engine ---");

        PollardRhoMillerRabinEngine engine = new PollardRhoMillerRabinEngine(20261201L);

        long[] targets = {
            1_000_000_007L * 1_000_000_009L, // 60-bit RSA-style semiprime (~10^18)
            (1L << 61) - 1L,                 // 9th Mersenne Prime (2^61 - 1)
            (1L << 59) - 1L,                 // Composite Mersenne Number (2^59 - 1)
            41_041L,                         // Carmichael Number (fools Fermat test!)
            9_007_199_254_740_881L           // Large 53-bit prime boundary check
        };
        String[] labels = {
            "60-bit Semiprime (1e9+7)*(1e9+9)",
            "Mersenne Prime (2^61 - 1)",
            "Composite Mersenne (2^59 - 1)",
            "Carmichael Number (41,041)",
            "53-bit Boundary Integer"
        };

        System.out.println("\n--- Executing O(N^(1/4)) Factoring & Exact Product Verification ---");
        for (int i = 0; i < targets.length; i++) {
            long n = targets[i];
            long startNs = System.nanoTime();
            boolean primeFlag = isPrime(n);
            List<Long> factors = engine.factorize(n);
            double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;

            // Cross-verify exact reconstruction and individual factor primality
            long reconstructed = 1L;
            boolean allPrime = true;
            for (long f : factors) {
                reconstructed *= f;
                if (!isPrime(f)) allPrime = false;
            }

            System.out.printf(
                "  %-32s | N = %,d%n    -> Prime? %-5b | Factors: %s | Verified: %b | Time: %.3f ms%n",
                labels[i], n, primeFlag, factors, (reconstructed == n && allPrime), elapsedMs
            );
        }

        System.out.println("\nStatus: 64-bit overflow neutralized and O(N^(1/2)) trial division collapsed to O(N^(1/4)) via Brent batched-GCD.");
    }
}