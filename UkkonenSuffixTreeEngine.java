import java.util.*;

public class UkkonenSuffixTreeEngine {

    // Mutable end-index box: all leaves share one global instance for O(1) Rule-1 extensions
    static class EndRef {
        int value;

        public EndRef(int value) {
            this.value = value;
        }
    }

    static class Node {
        final Map<Character, Node> children = new HashMap<>(4);
        int start;
        final EndRef end;
        Node suffixLink;
        int suffixIndex = -1; // Non-negative strictly on finalized leaves

        public Node(int start, EndRef end, Node defaultLink) {
            this.start = start;
            this.end = end;
            this.suffixLink = defaultLink;
        }

        public int edgeLength() {
            return end.value - start + 1;
        }

        public boolean isLeaf() {
            return children.isEmpty();
        }
    }

    private static final char SENTINEL = '$';

    private final String rawText;
    private final String text;
    private final Node root;
    private final EndRef globalLeafEnd = new EndRef(-1);

    // Ukkonen Active-Point State Machine
    private Node activeNode;
    private int activeEdgeIdx = -1;
    private int activeLength = 0;
    private int remainingSuffixCount = 0;
    private int totalNodesCreated = 1; // Counts root

    // O(N) Online Construction
    public UkkonenSuffixTreeEngine(String input) {
        if (input == null) {
            throw new IllegalArgumentException("Input string must not be null.");
        }
        if (input.indexOf(SENTINEL) != -1) {
            throw new IllegalArgumentException("Input string must not contain sentinel '$'.");
        }

        this.rawText = input;
        this.text = input + SENTINEL;
        this.root = new Node(-1, new EndRef(-1), null);
        this.root.suffixLink = root;
        this.activeNode = root;

        for (int pos = 0; pos < text.length(); pos++) {
            extendPhase(pos);
        }

        assignLeafSuffixIndices(root, 0);
    }

    // Processes character text[pos] online in amortized O(1) time
    private void extendPhase(int pos) {
        // Rule 1: Extend all existing leaves simultaneously in O(1)
        globalLeafEnd.value = pos;
        remainingSuffixCount++;
        Node lastCreatedInternal = null;

        while (remainingSuffixCount > 0) {
            if (activeLength == 0) {
                activeEdgeIdx = pos;
            }

            char edgeFirstChar = text.charAt(activeEdgeIdx);
            Node next = activeNode.children.get(edgeFirstChar);

            if (next == null) {
                // Rule 2 (Direct Leaf): No outgoing edge starts with edgeFirstChar
                Node leaf = new Node(pos, globalLeafEnd, root);
                activeNode.children.put(edgeFirstChar, leaf);
                totalNodesCreated++;

                if (lastCreatedInternal != null) {
                    lastCreatedInternal.suffixLink = activeNode;
                    lastCreatedInternal = null;
                }
            } else {
                // Skip/Count Trick: Jump past full edges whenever activeLength spans beyond 'next'
                int edgeLen = next.edgeLength();
                if (activeLength >= edgeLen) {
                    activeEdgeIdx += edgeLen;
                    activeLength -= edgeLen;
                    activeNode = next;
                    continue;
                }

                // Rule 3 (Show-Stopper): Character already exists along this edge -> stop phase!
                if (text.charAt(next.start + activeLength) == text.charAt(pos)) {
                    if (lastCreatedInternal != null && activeNode != root) {
                        lastCreatedInternal.suffixLink = activeNode;
                        lastCreatedInternal = null;
                    }
                    activeLength++;
                    break;
                }

                // Rule 2 (Mid-Edge Split): Split 'next' into internal node 'split' + new leaf
                EndRef splitEnd = new EndRef(next.start + activeLength - 1);
                Node split = new Node(next.start, splitEnd, root);
                activeNode.children.put(edgeFirstChar, split);
                totalNodesCreated++;

                Node newLeaf = new Node(pos, globalLeafEnd, root);
                split.children.put(text.charAt(pos), newLeaf);
                totalNodesCreated++;

                next.start += activeLength;
                split.children.put(text.charAt(next.start), next);

                if (lastCreatedInternal != null) {
                    lastCreatedInternal.suffixLink = split;
                }
                lastCreatedInternal = split;
            }

            remainingSuffixCount--;

            if (activeNode == root && activeLength > 0) {
                activeLength--;
                activeEdgeIdx = pos - remainingSuffixCount + 1;
            } else if (activeNode != root) {
                activeNode = activeNode.suffixLink;
            }
        }
    }

    // O(N) DFS to label every leaf with its exact 0-based suffix start index
    private void assignLeafSuffixIndices(Node node, int depthFromRoot) {
        if (node != root && node.isLeaf()) {
            node.suffixIndex = text.length() - depthFromRoot;
            return;
        }
        for (Node child : node.children.values()) {
            assignLeafSuffixIndices(child, depthFromRoot + child.edgeLength());
        }
    }

    // O(|P| + k) - Locates all exact 0-based starting positions of 'pattern' in rawText
    public List<Integer> locateAllOccurrences(String pattern) {
        if (pattern == null || pattern.isEmpty()) {
            return Collections.emptyList();
        }

        Node curr = root;
        int patIdx = 0;
        int patLen = pattern.length();

        while (patIdx < patLen) {
            Node next = curr.children.get(pattern.charAt(patIdx));
            if (next == null) {
                return Collections.emptyList();
            }

            int edgeLen = next.edgeLength();
            int checkLimit = Math.min(edgeLen, patLen - patIdx);
            for (int k = 0; k < checkLimit; k++) {
                if (text.charAt(next.start + k) != pattern.charAt(patIdx + k)) {
                    return Collections.emptyList();
                }
            }
            patIdx += checkLimit;
            curr = next;
        }

        List<Integer> positions = new ArrayList<>();
        collectSubtreeLeaves(curr, positions);
        Collections.sort(positions);
        return positions;
    }

    private void collectSubtreeLeaves(Node node, List<Integer> out) {
        if (node.isLeaf()) {
            if (node.suffixIndex < rawText.length()) {
                out.add(node.suffixIndex);
            }
            return;
        }
        for (Node child : node.children.values()) {
            collectSubtreeLeaves(child, out);
        }
    }

    // O(N) - Counts all distinct non-empty substrings of rawText (stripping terminal sentinel '$')
    public long countDistinctSubstrings() {
        return sumEdgeCharactersWithoutSentinel(root);
    }

    private long sumEdgeCharactersWithoutSentinel(Node node) {
        long total = 0L;
        for (Node child : node.children.values()) {
            // Every leaf edge terminates strictly with sentinel '$' -> subtract 1
            long validChars = child.edgeLength() - (child.isLeaf() ? 1L : 0L);
            total += validChars;
            if (!child.isLeaf()) {
                total += sumEdgeCharactersWithoutSentinel(child);
            }
        }
        return total;
    }

    // O(N) - Deepest non-root internal node directly yields the Longest Repeated Substring
    public String findLongestRepeatedSubstring() {
        int[] best = new int[]{0, -1}; // [maxDepth, endPosInText]
        dfsDeepestInternal(root, 0, best);
        if (best[0] == 0) {
            return "";
        }
        return text.substring(best[1] - best[0] + 1, best[1] + 1);
    }

    private void dfsDeepestInternal(Node node, int depth, int[] best) {
        if (node != root && !node.isLeaf() && depth > best[0]) {
            best[0] = depth;
            best[1] = node.end.value;
        }
        for (Node child : node.children.values()) {
            if (!child.isLeaf()) {
                dfsDeepestInternal(child, depth + child.edgeLength(), best);
            }
        }
    }

    public int getTotalNodesCreated() {
        return totalNodesCreated;
    }

    // Brute-force oracle for 100% mathematical verification on randomized strings
    private static long bruteDistinctSubstrings(String s) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < s.length(); i++) {
            for (int j = i + 1; j <= s.length(); j++) {
                seen.add(s.substring(i, j));
            }
        }
        return seen.size();
    }

    private static int bruteLongestRepeatedLength(String s) {
        Map<String, Integer> freq = new HashMap<>();
        int maxLen = 0;
        for (int i = 0; i < s.length(); i++) {
            for (int j = i + 1; j <= s.length(); j++) {
                String sub = s.substring(i, j);
                int count = freq.getOrDefault(sub, 0) + 1;
                freq.put(sub, count);
                if (count >= 2 && sub.length() > maxLen) {
                    maxLen = sub.length();
                }
            }
        }
        return maxLen;
    }

    private static List<Integer> bruteLocate(String s, String pat) {
        List<Integer> res = new ArrayList<>();
        for (int i = 0; i + pat.length() <= s.length(); i++) {
            if (s.startsWith(pat, i)) {
                res.add(i);
            }
        }
        return res;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Ukkonen O(N) Online Suffix Tree Engine ---");

        // Diagnostic 1: Classic Benchmark Strings
        String sample = "MISSISSIPPI";
        UkkonenSuffixTreeEngine st = new UkkonenSuffixTreeEngine(sample);

        System.out.println("\n--- Diagnostic 1: Linear-Time Indexing & Substring Forensics ('MISSISSIPPI') ---");
        System.out.printf("  Nodes Allocated (Bound <= 2N = %d) : %d nodes%n", 2 * (sample.length() + 1), st.getTotalNodesCreated());
        System.out.printf("  Exact Distinct Substrings          : %d (Oracle: %d)%n",
            st.countDistinctSubstrings(), bruteDistinctSubstrings(sample));
        System.out.printf("  Longest Repeated Substring         : '%s'%n", st.findLongestRepeatedSubstring());
        System.out.printf("  Offsets of 'ISSI'                  : %s%n", st.locateAllOccurrences("ISSI"));
        System.out.printf("  Offsets of 'SS'                    : %s%n", st.locateAllOccurrences("SS"));

        // Diagnostic 2: 100 Randomized High-Collision Strings (Alphabet {a, b, c}) vs Exhaustive Oracle
        System.out.println("\n--- Diagnostic 2: 100 Randomized Suffix-Link Stress Tests vs Brute-Force Oracle ---");
        Random rng = new Random(20261210L);
        int distinctMismatches = 0;
        int lrsMismatches = 0;
        int locateMismatches = 0;
        int boundViolations = 0;

        for (int trial = 0; trial < 100; trial++) {
            int len = 15 + rng.nextInt(35);
            StringBuilder sb = new StringBuilder(len);
            for (int i = 0; i < len; i++) {
                sb.append((char) ('a' + rng.nextInt(3))); // Dense 3-char alphabet triggers deep suffix-link cascades
            }
            String s = sb.toString();
            UkkonenSuffixTreeEngine engine = new UkkonenSuffixTreeEngine(s);

            if (engine.getTotalNodesCreated() > 2 * (len + 1)) boundViolations++;
            if (engine.countDistinctSubstrings() != bruteDistinctSubstrings(s)) distinctMismatches++;
            if (engine.findLongestRepeatedSubstring().length() != bruteLongestRepeatedLength(s)) lrsMismatches++;

            for (int q = 0; q < 10; q++) {
                int start = rng.nextInt(len);
                int qLen = 1 + rng.nextInt(Math.min(6, len - start));
                String pat = s.substring(start, start + qLen);
                if (!engine.locateAllOccurrences(pat).equals(bruteLocate(s, pat))) {
                    locateMismatches++;
                }
            }
        }

        System.out.printf(
            "  100 Strings Verified | Distinct Mismatches: %d | LRS Mismatches: %d | Locate Mismatches: %d | 2N Bound Violations: %d%n",
            distinctMismatches, lrsMismatches, locateMismatches, boundViolations
        );
        System.out.println("Status: O(N^2) suffix construction compressed to strict O(N) online time via Ukkonen active-point suffix links.");
    }
}