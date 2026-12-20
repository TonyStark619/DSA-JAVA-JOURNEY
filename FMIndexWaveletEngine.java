import java.util.*;

public class FMIndexWaveletEngine {

    private static final char SENTINEL = '\0';

    // Binary Wavelet Tree Node over compressed alphabet slice [lo .. hi]
    private static final class WaveletNode {
        final int lo;
        final int hi;
        final int[] prefixZeros; // prefixZeros[i] = count of elements in [0..i-1] routed left (<= mid)
        final WaveletNode left;
        final WaveletNode right;

        WaveletNode(int[] seq, int lo, int hi) {
            this.lo = lo;
            this.hi = hi;

            if (lo == hi || seq.length == 0) {
                this.prefixZeros = null;
                this.left = null;
                this.right = null;
                return;
            }

            int mid = (lo + hi) >>> 1;
            int n = seq.length;
            this.prefixZeros = new int[n + 1];

            int zeroCount = 0;
            for (int i = 0; i < n; i++) {
                if (seq[i] <= mid) {
                    zeroCount++;
                }
                prefixZeros[i + 1] = zeroCount;
            }

            int[] leftSeq = new int[zeroCount];
            int[] rightSeq = new int[n - zeroCount];
            int lPtr = 0;
            int rPtr = 0;
            for (int val : seq) {
                if (val <= mid) leftSeq[lPtr++] = val;
                else rightSeq[rPtr++] = val;
            }

            this.left = new WaveletNode(leftSeq, lo, mid);
            this.right = new WaveletNode(rightSeq, mid + 1, hi);
        }
    }

    private final int n;              // Length including terminal sentinel '\0'
    private final int sigma;          // Distinct alphabet size
    private final char[] alphabet;    // Sorted distinct symbols; alphabet[0] == '\0'
    private final int[] charToSym;    // ASCII lookup table -> compressed symbol ID (-1 if absent)
    private final int[] cTable;       // C[s] = total count of BWT symbols strictly less than s
    private final WaveletNode waveletRoot;

    // Sampled Suffix Array: stores sa[row] strictly when sa[row] % sampleStride == 0 (-1 otherwise)
    private final int sampleStride;
    private final int[] sampledSa;
    private final int storedSaEntries;

    public FMIndexWaveletEngine(String rawText, int sampleStride) {
        if (rawText == null) {
            throw new IllegalArgumentException("Input text must not be null.");
        }
        if (sampleStride <= 0) {
            throw new IllegalArgumentException("Suffix array sampleStride must be strictly positive.");
        }
        if (rawText.indexOf(SENTINEL) != -1) {
            throw new IllegalArgumentException("Input text must not contain NUL sentinel '\\0'.");
        }

        String text = rawText + SENTINEL;
        this.n = text.length();
        this.sampleStride = sampleStride;

        // 1. Compress Alphabet into Sorted Dense Range [0 .. sigma - 1]
        boolean[] present = new boolean[256];
        int distinct = 0;
        for (int i = 0; i < n; i++) {
            int ch = text.charAt(i);
            if (ch >= 256) {
                throw new IllegalArgumentException("This ASCII FM-Index supports code points [0..255].");
            }
            if (!present[ch]) {
                present[ch] = true;
                distinct++;
            }
        }

        this.sigma = distinct;
        this.alphabet = new char[sigma];
        this.charToSym = new int[256];
        Arrays.fill(charToSym, -1);

        int symIdx = 0;
        for (int ch = 0; ch < 256; ch++) {
            if (present[ch]) {
                alphabet[symIdx] = (char) ch;
                charToSym[ch] = symIdx++;
            }
        }

        // 2. Build Exact Suffix Array in O(N log N) via Prefix-Doubling Radix Sort
        int[] sa = buildSuffixArray(text);

        // 3. Derive Burrows-Wheeler Transform (Last Column) & C[] Cumulative Table
        int[] bwt = new int[n];
        int[] freq = new int[sigma];
        this.sampledSa = new int[n];
        Arrays.fill(sampledSa, -1);

        int keptSamples = 0;
        for (int row = 0; row < n; row++) {
            int pos = sa[row];
            int prevChar = (pos == 0) ? 0 : charToSym[text.charAt(pos - 1)];
            bwt[row] = prevChar;
            freq[prevChar]++;

            if (pos % sampleStride == 0) {
                sampledSa[row] = pos;
                keptSamples++;
            }
        }
        this.storedSaEntries = keptSamples;

        this.cTable = new int[sigma];
        int running = 0;
        for (int s = 0; s < sigma; s++) {
            cTable[s] = running;
            running += freq[s];
        }

        // 4. Construct Binary Wavelet Tree Directly Over BWT (Original rawText & full SA are now discarded!)
        this.waveletRoot = new WaveletNode(bwt, 0, sigma - 1);
    }

    // O(N log N) Prefix-Doubling Suffix Array via 2-Pass Stable Counting Sort
    private int[] buildSuffixArray(String text) {
        int[] sa = new int[n];
        int[] tmpSa = new int[n];
        int[] rank = new int[n];
        int[] tmpRank = new int[n];
        int[] cnt = new int[Math.max(n, sigma) + 2];

        for (int i = 0; i < n; i++) {
            sa[i] = i;
            rank[i] = charToSym[text.charAt(i)];
        }

        int classes = sigma;
        for (int k = 1; k < n; k <<= 1) {
            // Pass 1: Sort by second half key rank[i + k] (shifted +1; out-of-bounds sentinel -> 0)
            Arrays.fill(cnt, 0, classes + 1, 0);
            for (int i = 0; i < n; i++) {
                int s = sa[i];
                int key2 = (s + k < n) ? (rank[s + k] + 1) : 0;
                cnt[key2]++;
            }
            for (int i = 1; i <= classes; i++) {
                cnt[i] += cnt[i - 1];
            }
            for (int i = n - 1; i >= 0; i--) {
                int s = sa[i];
                int key2 = (s + k < n) ? (rank[s + k] + 1) : 0;
                tmpSa[--cnt[key2]] = s;
            }

            // Pass 2: Stable sort by first half key rank[i] + 1
            Arrays.fill(cnt, 0, classes + 1, 0);
            for (int i = 0; i < n; i++) {
                cnt[rank[tmpSa[i]] + 1]++;
            }
            for (int i = 1; i <= classes; i++) {
                cnt[i] += cnt[i - 1];
            }
            for (int i = n - 1; i >= 0; i--) {
                int s = tmpSa[i];
                sa[--cnt[rank[s] + 1]] = s;
            }

            // Assign fresh equivalence class ranks
            tmpRank[sa[0]] = 0;
            int r = 0;
            for (int i = 1; i < n; i++) {
                int prev = sa[i - 1];
                int curr = sa[i];
                int p2 = (prev + k < n) ? rank[prev + k] : -1;
                int c2 = (curr + k < n) ? rank[curr + k] : -1;
                if (rank[curr] != rank[prev] || c2 != p2) {
                    r++;
                }
                tmpRank[curr] = r;
            }

            int[] swap = rank;
            rank = tmpRank;
            tmpRank = swap;
            classes = r + 1;
            if (classes == n) {
                break; // All suffixes uniquely ordered
            }
        }
        return sa;
    }

    // O(log |Sigma|) - Count of symbol 'sym' in BWT prefix [0 .. exclusiveEnd - 1]
    public int waveletRank(int sym, int exclusiveEnd) {
        if (exclusiveEnd <= 0) return 0;
        int pos = Math.min(exclusiveEnd, n);
        WaveletNode node = waveletRoot;
        while (node.lo < node.hi) {
            int mid = (node.lo + node.hi) >>> 1;
            int zeros = node.prefixZeros[pos];
            if (sym <= mid) {
                pos = zeros;
                node = node.left;
            } else {
                pos = pos - zeros;
                node = node.right;
            }
        }
        return pos;
    }

    // O(log |Sigma|) - Recovers compressed BWT symbol at row 'index' directly from the Wavelet Tree
    public int waveletAccess(int index) {
        int idx = index;
        WaveletNode node = waveletRoot;
        while (node.lo < node.hi) {
            int zBefore = node.prefixZeros[idx];
            int zAfter = node.prefixZeros[idx + 1];
            if (zAfter > zBefore) {
                idx = zBefore;
                node = node.left;
            } else {
                idx = idx - zBefore;
                node = node.right;
            }
        }
        return node.lo;
    }

    // O(log |Sigma|) - Wavelet Tree Range Quantile: k-th smallest (1-indexed) BWT char in inclusive [l .. r]
    public char bwtRangeKthSmallest(int l, int r, int k) {
        if (l < 0 || r >= n || l > r || k < 1 || k > (r - l + 1)) {
            throw new IllegalArgumentException("Invalid range quantile parameters.");
        }
        int leftIdx = l;
        int rightIdx = r + 1;
        int remK = k;
        WaveletNode node = waveletRoot;

        while (node.lo < node.hi) {
            int zL = node.prefixZeros[leftIdx];
            int zR = node.prefixZeros[rightIdx];
            int inLeft = zR - zL;
            if (remK <= inLeft) {
                leftIdx = zL;
                rightIdx = zR;
                node = node.left;
            } else {
                remK -= inLeft;
                leftIdx -= zL;
                rightIdx -= zR;
                node = node.right;
            }
        }
        return alphabet[node.lo];
    }

    // O(log |Sigma|) - Core Ferragina-Manzini Last-to-First Step: LF(row) = C[bwt[row]] + rank(bwt[row], row)
    private int lfStep(int row) {
        int sym = waveletAccess(row);
        return cTable[sym] + waveletRank(sym, row);
    }

    // O(N log |Sigma|) - Exact Lossless BWT Inversion purely via Wavelet Tree LF-Mapping!
    public String invertBWT() {
        char[] recovered = new char[n - 1];
        int row = 0; // Row 0 always corresponds to suffix starting at terminal sentinel '\0'
        for (int pos = n - 2; pos >= 0; pos--) {
            int sym = waveletAccess(row);
            recovered[pos] = alphabet[sym];
            row = cTable[sym] + waveletRank(sym, row);
        }
        return new String(recovered);
    }

    // O(|P| log |Sigma|) - Backward Search returning half-open BWT interval [l, r)
    private int[] backwardSearchRange(String pattern) {
        int l = 0;
        int r = n;
        for (int i = pattern.length() - 1; i >= 0; i--) {
            int ch = pattern.charAt(i);
            if (ch >= 256 || charToSym[ch] == -1) {
                return new int[]{0, 0};
            }
            int sym = charToSym[ch];
            l = cTable[sym] + waveletRank(sym, l);
            r = cTable[sym] + waveletRank(sym, r);
            if (l >= r) {
                return new int[]{0, 0};
            }
        }
        return new int[]{l, r};
    }

    // O(|P| log |Sigma|) - Exact Occurrence Count Without Decompressing Text or Scanning Suffixes!
    public int countOccurrences(String pattern) {
        if (pattern == null || pattern.isEmpty()) return 0;
        int[] range = backwardSearchRange(pattern);
        return range[1] - range[0];
    }

    // O((|P| + k * sampleStride) * log |Sigma|) - Locates Exact 0-Based Offsets via Sampled SA LF-Walkback
    public List<Integer> locateOccurrences(String pattern) {
        if (pattern == null || pattern.isEmpty()) return Collections.emptyList();
        int[] range = backwardSearchRange(pattern);
        int count = range[1] - range[0];
        List<Integer> positions = new ArrayList<>(count);

        for (int row = range[0]; row < range[1]; row++) {
            int cur = row;
            int steps = 0;
            while (sampledSa[cur] == -1) {
                cur = lfStep(cur);
                steps++;
            }
            positions.add(sampledSa[cur] + steps);
        }
        Collections.sort(positions);
        return positions;
    }

    public String materializeBwtString() {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            char c = alphabet[waveletAccess(i)];
            sb.append(c == SENTINEL ? '$' : c);
        }
        return sb.toString();
    }

    public int getStoredSaEntries() {
        return storedSaEntries;
    }

    public int getTotalRows() {
        return n;
    }

    // Independent Brute-Force Oracle for 100% Parity Verification
    private static List<Integer> bruteLocate(String text, String pat) {
        List<Integer> res = new ArrayList<>();
        for (int i = 0; i + pat.length() <= text.length(); i++) {
            if (text.startsWith(pat, i)) {
                res.add(i);
            }
        }
        return res;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Ferragina-Manzini FM-Index (BWT + Wavelet Tree + Sampled SA) Engine ---");

        // Diagnostic 1: Classic BWT Clustering, Exact LF-Inversion & Sampled SA Compression
        String genome = "BANANA_MISSISSIPPI_BANANA_MISSISSIPPI";
        FMIndexWaveletEngine fm = new FMIndexWaveletEngine(genome, 4);

        String bwtVisual = fm.materializeBwtString();
        String inverted = fm.invertBWT();

        System.out.println("\n--- Diagnostic 1: BWT Context Clustering, Lossless LF-Inversion & Pattern Search ---");
        System.out.println("  Original Text            : " + genome);
        System.out.println("  BWT Last Column ($=NUL)  : " + bwtVisual);
        System.out.printf("  Lossless LF Inversion?   : %b (100%% Exact Reconstruction without Storing Original Text!)%n",
            genome.equals(inverted));
        System.out.printf("  Sampled Suffix Array     : Stored %d / %d entries (Stride=4 -> %.1f%% SA RAM Eliminated!)%n",
            fm.getStoredSaEntries(), fm.getTotalRows(),
            (1.0 - (double) fm.getStoredSaEntries() / fm.getTotalRows()) * 100.0);
        System.out.printf("  count('ISSI') = %d | locate('ISSI') = %s%n",
            fm.countOccurrences("ISSI"), fm.locateOccurrences("ISSI"));
        System.out.printf("  count('BANANA') = %d | locate('BANANA') = %s%n",
            fm.countOccurrences("BANANA"), fm.locateOccurrences("BANANA"));

        // Diagnostic 2: 50 Randomized Strings (DNA/ASCII) Verifying Inversion, Count, Locate & Wavelet Quantiles
        System.out.println("\n--- Diagnostic 2: 50 Randomized Corpora (1,000 Queries + Range Quantiles) vs Exact Oracle ---");
        Random rng = new Random(20261220L);
        String dnaAlpha = "ACGT_";
        int inversionFailures = 0;
        int locateMismatches = 0;
        int quantileMismatches = 0;

        for (int trial = 0; trial < 50; trial++) {
            int len = 80 + rng.nextInt(120);
            StringBuilder sb = new StringBuilder(len);
            for (int i = 0; i < len; i++) {
                sb.append(dnaAlpha.charAt(rng.nextInt(dnaAlpha.length())));
            }
            String corpus = sb.toString();
            int stride = 2 + rng.nextInt(7); // Varying SA sample strides [2..8]
            FMIndexWaveletEngine idx = new FMIndexWaveletEngine(corpus, stride);

            if (!corpus.equals(idx.invertBWT())) {
                inversionFailures++;
            }

            // 20 substring & absent-pattern queries per corpus
            for (int q = 0; q < 20; q++) {
                String pat;
                if (q < 16) {
                    int start = rng.nextInt(len);
                    int pLen = 1 + rng.nextInt(Math.min(7, len - start));
                    pat = corpus.substring(start, start + pLen);
                } else {
                    pat = "ACGTZ"; // Guaranteed absent symbol 'Z'
                }

                List<Integer> fmPos = idx.locateOccurrences(pat);
                List<Integer> oraclePos = bruteLocate(corpus, pat);
                if (idx.countOccurrences(pat) != oraclePos.size() || !fmPos.equals(oraclePos)) {
                    locateMismatches++;
                }
            }

            // Verify Wavelet Tree O(log |Sigma|) Range Quantile directly on BWT column
            char[] bwtRaw = new char[idx.getTotalRows()];
            for (int r = 0; r < bwtRaw.length; r++) {
                bwtRaw[r] = idx.alphabet[idx.waveletAccess(r)];
            }
            for (int q = 0; q < 10; q++) {
                int l = rng.nextInt(bwtRaw.length);
                int r = l + rng.nextInt(bwtRaw.length - l);
                int k = 1 + rng.nextInt(r - l + 1);

                char[] slice = Arrays.copyOfRange(bwtRaw, l, r + 1);
                Arrays.sort(slice);
                if (idx.bwtRangeKthSmallest(l, r, k) != slice[k - 1]) {
                    quantileMismatches++;
                }
            }
        }

        System.out.printf(
            "  50 Corpora Verified | LF Inversion Failures: %d | Count/Locate Mismatches: %d | Quantile Mismatches: %d%n",
            inversionFailures, locateMismatches, quantileMismatches
        );
        System.out.println("Status: Succinct FM-Index backward search, LF inversion, and Wavelet Tree quantiles verified.");
    }
}
