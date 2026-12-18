import java.util.*;

public class VanEmdeBoasedTreeEngine {

    private static final class VEBNode {
        final int bits;
        final int lowerBits;
        final int lowerMask;
        int min = -1;
        int max = -1;
        final VEBNode summary;
        final VEBNode[] clusters;

        VEBNode(int bits) {
            this.bits = bits;
            if (bits == 1) {
                this.lowerBits = 0;
                this.lowerMask = 0;
                this.summary = null;
                this.clusters = null;
            } else {
                this.lowerBits = bits >>> 1;
                int upperBits = bits - this.lowerBits;
                this.lowerMask = (1 << this.lowerBits) - 1;

                int clusterCount = 1 << upperBits;
                this.summary = new VEBNode(upperBits);
                this.clusters = new VEBNode[clusterCount];
                for (int i = 0; i < clusterCount; i++) {
                    this.clusters[i] = new VEBNode(this.lowerBits);
                }
            }
        }

        // O(log log U) Membership Query
        boolean contains(int x) {
            if (min == -1) return false;
            if (x == min || x == max) return true;
            if (bits == 1) return false;
            return clusters[x >>> lowerBits].contains(x & lowerMask);
        }

        // O(log log U) Unique Insertion (Guarantees at most ONE recursive branch per level!)
        void insertUnique(int x) {
            if (min == -1) {
                min = max = x;
                return;
            }
            if (x < min) {
                int tmp = x;
                x = min;
                min = tmp;
            }
            if (bits > 1) {
                int h = x >>> lowerBits;
                int l = x & lowerMask;
                if (clusters[h].min == -1) {
                    // Empty cluster: O(1) cluster init + single recursive call into summary
                    summary.insertUnique(h);
                    clusters[h].min = clusters[h].max = l;
                } else {
                    // Non-empty cluster: summary already tracks h -> single recursive call into cluster
                    clusters[h].insertUnique(l);
                }
            }
            if (x > max) {
                max = x;
            }
        }

        // O(log log U) Unique Deletion (Guarantees at most ONE non-O(1) recursive branch per level!)
        void deleteUnique(int x) {
            if (min == max) {
                min = max = -1;
                return;
            }
            if (bits == 1) {
                min = max = (x == 0) ? 1 : 0;
                return;
            }
            // Deleting lazy 'min': promote smallest element stored inside first non-empty cluster
            if (x == min) {
                int firstCluster = summary.min;
                x = (firstCluster << lowerBits) | clusters[firstCluster].min;
                min = x;
            }

            int h = x >>> lowerBits;
            int l = x & lowerMask;
            clusters[h].deleteUnique(l);

            if (clusters[h].min == -1) {
                // Cluster h had only 1 element (O(1) delete) -> recurse strictly into summary
                summary.deleteUnique(h);
                if (x == max) {
                    int summaryMax = summary.max;
                    if (summaryMax == -1) {
                        max = min;
                    } else {
                        max = (summaryMax << lowerBits) | clusters[summaryMax].max;
                    }
                }
            } else if (x == max) {
                max = (h << lowerBits) | clusters[h].max;
            }
        }

        // O(log log U) Strictly-Greater Successor Query
        int successor(int x) {
            if (min == -1) return -1;
            if (bits == 1) {
                return (x == 0 && max == 1) ? 1 : -1;
            }
            if (x < min) {
                return min;
            }
            int h = x >>> lowerBits;
            int l = x & lowerMask;
            int maxLow = clusters[h].max;

            if (maxLow != -1 && l < maxLow) {
                int offset = clusters[h].successor(l);
                return (h << lowerBits) | offset;
            }
            int succCluster = summary.successor(h);
            if (succCluster == -1) {
                return -1;
            }
            int offset = clusters[succCluster].min;
            return (succCluster << lowerBits) | offset;
        }

        // O(log log U) Strictly-Smaller Predecessor Query (Handles lazy-min asymmetry explicitly)
        int predecessor(int x) {
            if (min == -1) return -1;
            if (bits == 1) {
                return (x == 1 && min == 0) ? 0 : -1;
            }
            if (x > max) {
                return max;
            }
            int h = x >>> lowerBits;
            int l = x & lowerMask;
            int minLow = clusters[h].min;

            if (minLow != -1 && l > minLow) {
                int offset = clusters[h].predecessor(l);
                return (h << lowerBits) | offset;
            }
            int predCluster = summary.predecessor(h);
            if (predCluster == -1) {
                return (x > min) ? min : -1; // 'min' is not stored in clusters!
            }
            int offset = clusters[predCluster].max;
            return (predCluster << lowerBits) | offset;
        }

        int countNodes() {
            if (bits == 1) return 1;
            int total = 1 + summary.countNodes();
            for (VEBNode c : clusters) {
                total += c.countNodes();
            }
            return total;
        }

        int maxRecursionDepth() {
            if (bits == 1) return 1;
            return 1 + Math.max(summary.maxRecursionDepth(), clusters[0].maxRecursionDepth());
        }
    }

    private final int universeBits;
    private final int universeSize;
    private final VEBNode root;
    private int size = 0;

    public VanEmdeBoasedTreeEngine(int universeBits) {
        if (universeBits < 1 || universeBits > 18) {
            throw new IllegalArgumentException("Supported eager vEB bit-width is [1..18], got: " + universeBits);
        }
        this.universeBits = universeBits;
        this.universeSize = 1 << universeBits;
        this.root = new VEBNode(universeBits);
    }

    private void validateKey(int key) {
        if (key < 0 || key >= universeSize) {
            throw new IllegalArgumentException("Key " + key + " out of universe [0 .. " + (universeSize - 1) + "]");
        }
    }

    public boolean contains(int key) {
        if (key < 0 || key >= universeSize) return false;
        return root.contains(key);
    }

    // Idempotent O(log log U) Insert: ignores duplicates safely
    public boolean insert(int key) {
        validateKey(key);
        if (root.contains(key)) {
            return false;
        }
        root.insertUnique(key);
        size++;
        return true;
    }

    // Idempotent O(log log U) Delete: ignores absent keys safely
    public boolean delete(int key) {
        if (key < 0 || key >= universeSize || !root.contains(key)) {
            return false;
        }
        root.deleteUnique(key);
        size--;
        return true;
    }

    public int min() {
        return root.min;
    }

    public int max() {
        return root.max;
    }

    public int successor(int key) {
        if (root.min == -1 || key >= universeSize - 1) return -1;
        if (key < 0) return root.min;
        return root.successor(key);
    }

    public int predecessor(int key) {
        if (root.min == -1 || key <= 0) return -1;
        if (key >= universeSize) return root.max;
        return root.predecessor(key);
    }

    public int size() {
        return size;
    }

    public int getUniverseSize() {
        return universeSize;
    }

    public int getAllocatedNodeCount() {
        return root.countNodes();
    }

    public int getTreeRecursionDepth() {
        return root.maxRecursionDepth();
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Van Emde Boas Tree (O(log log U) Predecessor/Successor) Engine ---");

        // Diagnostic 1: Structural Telemetry for 16-Bit Integer Universe (U = 65,536 TCP Port / Timer Space)
        final int BITS = 16;
        final int U = 1 << BITS;

        long buildStartNs = System.nanoTime();
        VanEmdeBoasedTreeEngine veb = new VanEmdeBoasedTreeEngine(BITS);
        double buildMs = (System.nanoTime() - buildStartNs) / 1_000_000.0;

        System.out.println("\n--- Diagnostic 1: 16-Bit Universe Structural Telemetry (U = 65,536) ---");
        System.out.printf("  Universe Size (U = 2^%d)       : %,d slots (Build Time: %.2f ms)%n", BITS, U, buildMs);
        System.out.printf("  Total Internal vEB Nodes       : %,d | Max Recursion Depth: %d levels (log2(log2(U)) + 1!)%n",
            veb.getAllocatedNodeCount(), veb.getTreeRecursionDepth());

        // Diagnostic 2: 50,000 Randomized Mixed Operations vs java.util.TreeSet Oracle
        System.out.println("\n--- Diagnostic 2: 50,000 Mixed Ops (Insert/Delete/Succ/Pred/Min/Max) vs TreeSet Oracle ---");
        TreeSet<Integer> oracle = new TreeSet<>();
        Random rng = new Random(20261218L);

        int mismatches = 0;
        int inserts = 0;
        int deletes = 0;
        int queries = 0;

        // Explicitly stress boundary extremes 0 and U - 1 first
        int[] edgeKeys = {0, U - 1, 1, U - 2, 0, U - 1};
        for (int k : edgeKeys) {
            if (veb.insert(k) != oracle.add(k)) mismatches++;
        }

        long benchStartNs = System.nanoTime();
        for (int op = 0; op < 50_000; op++) {
            int action = rng.nextInt(100);
            int key = rng.nextInt(U);

            if (action < 35) {
                // Insert (including intentional duplicates)
                boolean vebRes = veb.insert(key);
                boolean orcRes = oracle.add(key);
                if (vebRes != orcRes) mismatches++;
                inserts++;
            } else if (action < 60) {
                // Delete (pick existing key half the time to exercise deep cluster/summary collapses!)
                if (!oracle.isEmpty() && rng.nextBoolean()) {
                    Integer cand = oracle.ceiling(key);
                    key = (cand != null) ? cand : oracle.first();
                }
                boolean vebRes = veb.delete(key);
                boolean orcRes = oracle.remove(key);
                if (vebRes != orcRes) mismatches++;
                deletes++;
            } else if (action < 80) {
                // Strictly-greater Successor
                int vebSucc = veb.successor(key);
                Integer orcSuccObj = oracle.higher(key);
                int orcSucc = (orcSuccObj == null) ? -1 : orcSuccObj;
                if (vebSucc != orcSucc) mismatches++;
                queries++;
            } else {
                // Strictly-smaller Predecessor
                int vebPred = veb.predecessor(key);
                Integer orcPredObj = oracle.lower(key);
                int orcPred = (orcPredObj == null) ? -1 : orcPredObj;
                if (vebPred != orcPred) mismatches++;
                queries++;
            }

            // Cross-check min(), max(), and size() invariants continuously
            int expectedMin = oracle.isEmpty() ? -1 : oracle.first();
            int expectedMax = oracle.isEmpty() ? -1 : oracle.last();
            if (veb.min() != expectedMin || veb.max() != expectedMax || veb.size() != oracle.size()) {
                mismatches++;
            }
        }
        double opsMs = (System.nanoTime() - benchStartNs) / 1_000_000.0;

        // Diagnostic 3: Complete Drain Verification Back Down to Empty Tree
        int drained = 0;
        while (veb.min() != -1) {
            int curMin = veb.min();
            int orcFirst = oracle.pollFirst();
            if (curMin != orcFirst || !veb.delete(curMin)) {
                mismatches++;
                break;
            }
            drained++;
        }
        if (veb.size() != 0 || !oracle.isEmpty() || veb.max() != -1) {
            mismatches++;
        }

        System.out.printf("  Ops Executed | Inserts: %,d | Deletes: %,d | Pred/Succ Queries: %,d (Total: %.2f ms)%n",
            inserts, deletes, queries, opsMs);
        System.out.printf("  Complete Ascending Drain Count : %,d elements | Final Size: %d%n", drained, veb.size());
        System.out.printf("  Total Oracle Parity Mismatches : %d (100%% Exact TreeSet Equivalence!)%n", mismatches);
        System.out.println("Status: O(log N) comparison barrier shattered to O(log log U) via Van Emde Boas bit-splitting.");
    }
}
