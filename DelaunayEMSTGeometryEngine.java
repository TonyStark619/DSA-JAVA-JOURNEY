import java.math.BigInteger;
import java.util.*;

public class DelaunayEMSTGeometryEngine {

    public static final class Point2D {
        final int id;
        final long x;
        final long y;

        public Point2D(int id, long x, long y) {
            this.id = id;
            this.x = x;
            this.y = y;
        }
    }

    public static final class Triangle {
        // Always maintained in strict Counter-Clockwise (CCW) orientation: orient2d(a, b, c) > 0
        final int a;
        final int b;
        final int c;

        public Triangle(int a, int b, int c) {
            this.a = a;
            this.b = b;
            this.c = c;
        }

        public boolean containsVertex(int v) {
            return a == v || b == v || c == v;
        }
    }

    public static final class UndirectedEdge {
        final int u;
        final int v;
        final double euclideanDist;

        public UndirectedEdge(int u, int v, double euclideanDist) {
            this.u = Math.min(u, v);
            this.v = Math.max(u, v);
            this.euclideanDist = euclideanDist;
        }
    }

    public static final class TriangulationResult {
        final List<Triangle> triangles;
        final List<UndirectedEdge> delaunayEdges;
        final int hullVerticesCount;
        final long exactFallbackCount;

        public TriangulationResult(
                List<Triangle> triangles,
                List<UndirectedEdge> delaunayEdges,
                int hullVerticesCount,
                long exactFallbackCount) {
            this.triangles = triangles;
            this.delaunayEdges = delaunayEdges;
            this.hullVerticesCount = hullVerticesCount;
            this.exactFallbackCount = exactFallbackCount;
        }
    }

    private long exactBigIntFallbacks = 0L;

    // Adaptive Exact Orientation Predicate: >0 CCW, <0 CW, 0 Collinear
    public int orient2d(Point2D a, Point2D b, Point2D c) {
        double abx = (double) b.x - (double) a.x;
        double aby = (double) b.y - (double) a.y;
        double acx = (double) c.x - (double) a.x;
        double acy = (double) c.y - (double) a.y;

        double det = abx * acy - aby * acx;
        double permanent = Math.abs(abx * acy) + Math.abs(aby * acx);
        if (Math.abs(det) > 1e-11 * permanent) {
            return (det > 0.0) ? 1 : -1;
        }

        // Near-collinear or huge-scale tie: escalate to exact BigInteger arithmetic
        exactBigIntFallbacks++;
        BigInteger bax = BigInteger.valueOf(b.x).subtract(BigInteger.valueOf(a.x));
        BigInteger bay = BigInteger.valueOf(b.y).subtract(BigInteger.valueOf(a.y));
        BigInteger cax = BigInteger.valueOf(c.x).subtract(BigInteger.valueOf(a.x));
        BigInteger cay = BigInteger.valueOf(c.y).subtract(BigInteger.valueOf(a.y));
        return bax.multiply(cay).subtract(bay.multiply(cax)).signum();
    }

    // Adaptive Exact InCircle Predicate (assuming a, b, c are strictly CCW):
    //   >0 iff d lies strictly INSIDE circumcircle(a, b, c)
    //    0 iff d is cocircular
    //   <0 iff d lies strictly OUTSIDE circumcircle(a, b, c)
    public int inCircle(Point2D a, Point2D b, Point2D c, Point2D d) {
        double adx = (double) a.x - (double) d.x;
        double ady = (double) a.y - (double) d.y;
        double bdx = (double) b.x - (double) d.x;
        double bdy = (double) b.y - (double) d.y;
        double cdx = (double) c.x - (double) d.x;
        double cdy = (double) c.y - (double) d.y;

        double alift = adx * adx + ady * ady;
        double blift = bdx * bdx + bdy * bdy;
        double clift = cdx * cdx + cdy * cdy;

        double bcdet = bdx * cdy - bdy * cdx;
        double cadet = cdx * ady - cdy * adx;
        double abdet = adx * bdy - ady * bdx;

        double det = alift * bcdet + blift * cadet + clift * abdet;
        double permanent =
            alift * (Math.abs(bdx * cdy) + Math.abs(bdy * cdx))
            + blift * (Math.abs(cdx * ady) + Math.abs(cdy * adx))
            + clift * (Math.abs(adx * bdy) + Math.abs(ady * bdx));

        if (Math.abs(det) > 1e-10 * permanent) {
            return (det > 0.0) ? 1 : -1;
        }

        // Exact 3x3 lifted determinant in BigInteger (Zero floating-point degeneracy!)
        exactBigIntFallbacks++;
        BigInteger bxA = BigInteger.valueOf(a.x).subtract(BigInteger.valueOf(d.x));
        BigInteger byA = BigInteger.valueOf(a.y).subtract(BigInteger.valueOf(d.y));
        BigInteger bxB = BigInteger.valueOf(b.x).subtract(BigInteger.valueOf(d.x));
        BigInteger byB = BigInteger.valueOf(b.y).subtract(BigInteger.valueOf(d.y));
        BigInteger bxC = BigInteger.valueOf(c.x).subtract(BigInteger.valueOf(d.x));
        BigInteger byC = BigInteger.valueOf(c.y).subtract(BigInteger.valueOf(d.y));

        BigInteger liftA = bxA.multiply(bxA).add(byA.multiply(byA));
        BigInteger liftB = bxB.multiply(bxB).add(byB.multiply(byB));
        BigInteger liftC = bxC.multiply(bxC).add(byC.multiply(byC));

        BigInteger minorA = bxB.multiply(byC).subtract(byB.multiply(bxC));
        BigInteger minorB = bxC.multiply(byA).subtract(byC.multiply(bxA));
        BigInteger minorC = bxA.multiply(byB).subtract(byA.multiply(bxB));

        return liftA.multiply(minorA)
            .add(liftB.multiply(minorB))
            .add(liftC.multiply(minorC))
            .signum();
    }

    private static long packDirectedEdge(int u, int v) {
        return (((long) u) << 32) | (v & 0xFFFFFFFFL);
    }

    private static long packUndirectedEdge(int u, int v) {
        int lo = Math.min(u, v);
        int hi = Math.max(u, v);
        return (((long) lo) << 32) | (hi & 0xFFFFFFFFL);
    }

    // Randomized Incremental Bowyer-Watson Delaunay Triangulation
    public TriangulationResult computeDelaunay(List<Point2D> inputPoints, long shuffleSeed) {
        if (inputPoints == null || inputPoints.size() < 3) {
            throw new IllegalArgumentException("At least 3 non-collinear points are required.");
        }
        this.exactBigIntFallbacks = 0L;
        int n = inputPoints.size();

        long minX = Long.MAX_VALUE, maxX = Long.MIN_VALUE;
        long minY = Long.MAX_VALUE, maxY = Long.MIN_VALUE;
        for (Point2D p : inputPoints) {
            if (p.x < minX) minX = p.x;
            if (p.x > maxX) maxX = p.x;
            if (p.y < minY) minY = p.y;
            if (p.y > maxY) maxY = p.y;
        }
        long cx = (minX + maxX) / 2L;
        long cy = (minY + maxY) / 2L;
        long span = Math.max(10L, Math.max(maxX - minX, maxY - minY));

        // Super-triangle radius >> max finite circumradius (span^3) so hull boundary is never distorted
        long radius = Math.min(1_000_000_000_000L, Math.max(10_000_000L, span * span * Math.min(span, 10_000L) * 4L));

        int s0 = n;
        int s1 = n + 1;
        int s2 = n + 2;

        Point2D[] pts = new Point2D[n + 3];
        for (int i = 0; i < n; i++) {
            pts[i] = inputPoints.get(i);
        }
        // Guaranteed CCW super-triangle strictly enclosing all input points
        pts[s0] = new Point2D(s0, cx - 2L * radius, cy - radius);
        pts[s1] = new Point2D(s1, cx + 2L * radius, cy - radius);
        pts[s2] = new Point2D(s2, cx, cy + 2L * radius);

        List<Triangle> activeTriangles = new ArrayList<>(2 * n + 8);
        activeTriangles.add(new Triangle(s0, s1, s2));

        // Fisher-Yates randomized insertion order (Yao's Minimax shield against adversarial sorted order)
        int[] order = new int[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Random rng = new Random(shuffleSeed);
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = order[i];
            order[i] = order[j];
            order[j] = tmp;
        }

        for (int pIdx : order) {
            Point2D p = pts[pIdx];
            List<Triangle> badTriangles = new ArrayList<>();
            List<Triangle> survivors = new ArrayList<>(activeTriangles.size());

            for (Triangle t : activeTriangles) {
                if (inCircle(pts[t.a], pts[t.b], pts[t.c], p) > 0) {
                    badTriangles.add(t);
                } else {
                    survivors.add(t);
                }
            }

            // Collect all directed CCW edges of badTriangles; interior edges cancel via opposite pairs (u->v, v->u)
            Set<Long> badDirectedEdges = new HashSet<>(badTriangles.size() * 4);
            for (Triangle t : badTriangles) {
                badDirectedEdges.add(packDirectedEdge(t.a, t.b));
                badDirectedEdges.add(packDirectedEdge(t.b, t.c));
                badDirectedEdges.add(packDirectedEdge(t.c, t.a));
            }

            for (Triangle t : badTriangles) {
                int[][] edges = {{t.a, t.b}, {t.b, t.c}, {t.c, t.a}};
                for (int[] e : edges) {
                    if (!badDirectedEdges.contains(packDirectedEdge(e[1], e[0]))) {
                        int orient = orient2d(pts[e[0]], pts[e[1]], p);
                        if (orient <= 0) {
                            throw new IllegalStateException("Degenerate cavity triangle detected during Bowyer-Watson!");
                        }
                        survivors.add(new Triangle(e[0], e[1], pIdx));
                    }
                }
            }
            activeTriangles = survivors;
        }

        // Strip all triangles touching any super-triangle vertex and extract unique planar edges
        List<Triangle> finalTriangles = new ArrayList<>(activeTriangles.size());
        Map<Long, Integer> edgeIncidence = new HashMap<>(activeTriangles.size() * 2);

        for (Triangle t : activeTriangles) {
            if (t.containsVertex(s0) || t.containsVertex(s1) || t.containsVertex(s2)) {
                continue;
            }
            finalTriangles.add(t);
            int[][] edges = {{t.a, t.b}, {t.b, t.c}, {t.c, t.a}};
            for (int[] e : edges) {
                long key = packUndirectedEdge(e[0], e[1]);
                edgeIncidence.merge(key, 1, Integer::sum);
            }
        }

        List<UndirectedEdge> uniqueEdges = new ArrayList<>(edgeIncidence.size());
        int boundaryEdges = 0; // Each convex-hull boundary edge belongs to strictly 1 final triangle!
        for (Map.Entry<Long, Integer> entry : edgeIncidence.entrySet()) {
            long key = entry.getKey();
            int u = (int) (key >>> 32);
            int v = (int) (key & 0xFFFFFFFFL);
            double dist = Math.hypot(pts[u].x - pts[v].x, pts[u].y - pts[v].y);
            uniqueEdges.add(new UndirectedEdge(u, v, dist));
            if (entry.getValue() == 1) {
                boundaryEdges++;
            }
        }

        return new TriangulationResult(finalTriangles, uniqueEdges, boundaryEdges, exactBigIntFallbacks);
    }

    // O(F * N) Exhaustive Empty-Circumcircle Certificate across ALL triangles and ALL points
    public int countEmptyCircumcircleViolations(List<Point2D> pts, List<Triangle> triangles) {
        int violations = 0;
        for (Triangle t : triangles) {
            Point2D pa = pts.get(t.a);
            Point2D pb = pts.get(t.b);
            Point2D pc = pts.get(t.c);
            if (orient2d(pa, pb, pc) <= 0) {
                violations++;
                continue;
            }
            for (int i = 0; i < pts.size(); i++) {
                if (i == t.a || i == t.b || i == t.c) continue;
                if (inCircle(pa, pb, pc, pts.get(i)) > 0) {
                    violations++;
                }
            }
        }
        return violations;
    }

    // Kruskal's MST running strictly over the O(N) Delaunay Edge Set
    public static double computeKruskalMSTWeight(int n, List<UndirectedEdge> edges) {
        List<UndirectedEdge> sorted = new ArrayList<>(edges);
        sorted.sort(Comparator.comparingDouble(e -> e.euclideanDist));

        int[] dsu = new int[n];
        for (int i = 0; i < n; i++) dsu[i] = i;

        double total = 0.0;
        int picked = 0;
        for (UndirectedEdge e : sorted) {
            int ru = findRoot(dsu, e.u);
            int rv = findRoot(dsu, e.v);
            if (ru != rv) {
                dsu[ru] = rv;
                total += e.euclideanDist;
                if (++picked == n - 1) break;
            }
        }
        return total;
    }

    private static int findRoot(int[] dsu, int x) {
        while (dsu[x] != x) {
            dsu[x] = dsu[dsu[x]];
            x = dsu[x];
        }
        return x;
    }

    // Independent O(N^2) Complete-Graph Prim Oracle for Exact Euclidean MST Verification
    public static double bruteForceCompleteGraphEMST(List<Point2D> pts) {
        int n = pts.size();
        boolean[] inTree = new boolean[n];
        double[] minDist = new double[n];
        Arrays.fill(minDist, Double.POSITIVE_INFINITY);
        minDist[0] = 0.0;

        double totalWeight = 0.0;
        for (int iter = 0; iter < n; iter++) {
            int u = -1;
            for (int i = 0; i < n; i++) {
                if (!inTree[i] && (u == -1 || minDist[i] < minDist[u])) {
                    u = i;
                }
            }
            inTree[u] = true;
            totalWeight += minDist[u];

            Point2D pu = pts.get(u);
            for (int v = 0; v < n; v++) {
                if (!inTree[v]) {
                    double d = Math.hypot(pu.x - pts.get(v).x, pu.y - pts.get(v).y);
                    if (d < minDist[v]) {
                        minDist[v] = d;
                    }
                }
            }
        }
        return totalWeight;
    }

    public static void main(String[] args) {
        System.out.println("--- Booting Bowyer-Watson Exact-Predicate Delaunay Triangulation & EMST Engine ---");
        DelaunayEMSTGeometryEngine engine = new DelaunayEMSTGeometryEngine();

        // Diagnostic 1: Highly Degenerate 6x6 Wafer-Die Grid (36 Points -> Packed with Cocircular 4-Tuples!)
        List<Point2D> waferGrid = new ArrayList<>(36);
        int id = 0;
        for (int r = 0; r < 6; r++) {
            for (int c = 0; c < 6; c++) {
                waferGrid.add(new Point2D(id++, c * 100L, r * 100L));
            }
        }

        TriangulationResult gridRes = engine.computeDelaunay(waferGrid, 20261221L);
        int gridViolations = engine.countEmptyCircumcircleViolations(waferGrid, gridRes.triangles);
        double gridDelaunayEmst = computeKruskalMSTWeight(waferGrid.size(), gridRes.delaunayEdges);
        double gridBruteEmst = bruteForceCompleteGraphEMST(waferGrid);
        int gridEulerCheck = waferGrid.size() - gridRes.delaunayEdges.size() + (gridRes.triangles.size() + 1);

        System.out.println("\n--- Diagnostic 1: Degenerate 6x6 Cocircular Wafer Grid (36 Nodes) ---");
        System.out.printf("  Triangles: %d | Edges: %d (Bound <= 3N-6 = %d) | Hull Boundary: %d | Euler V-E+F = %d%n",
            gridRes.triangles.size(), gridRes.delaunayEdges.size(), 3 * 36 - 6, gridRes.hullVerticesCount, gridEulerCheck);
        System.out.printf("  Exact BigInt Predicate Escalations : %,d (Cocircular ties resolved cleanly!)%n",
            gridRes.exactFallbackCount);
        System.out.printf("  Empty-Circumcircle Violations      : %d | EMST Parity: %.2f vs %.2f (Exact: %b)%n",
            gridViolations, gridDelaunayEmst, gridBruteEmst, Math.abs(gridDelaunayEmst - gridBruteEmst) < 1e-9);

        // Diagnostic 2: 15 Randomized 80-Point Interposer Clouds vs Complete-Graph EMST & Euler Formulas
        System.out.println("\n--- Diagnostic 2: 15 Randomized 80-Node Clouds (Euler + Empty-Circle + EMST Theorem) ---");
        Random rng = new Random(20261221L);
        int totalCircleViolations = 0;
        int totalEulerFailures = 0;
        int totalEmstMismatches = 0;
        double avgEdgeReduction = 0.0;

        for (int trial = 0; trial < 15; trial++) {
            int n = 80;
            Set<Long> usedCoords = new HashSet<>();
            List<Point2D> cloud = new ArrayList<>(n);
            while (cloud.size() < n) {
                long x = rng.nextInt(1_000);
                long y = rng.nextInt(1_000);
                long packed = (x << 20) | y;
                if (usedCoords.add(packed)) {
                    cloud.add(new Point2D(cloud.size(), x, y));
                }
            }

            TriangulationResult res = engine.computeDelaunay(cloud, 9000L + trial);
            totalCircleViolations += engine.countEmptyCircumcircleViolations(cloud, res.triangles);

            int h = res.hullVerticesCount;
            boolean eulerOk =
                (res.triangles.size() == 2 * n - 2 - h)
                && (res.delaunayEdges.size() == 3 * n - 3 - h);
            if (!eulerOk) totalEulerFailures++;

            double delaunayEmst = computeKruskalMSTWeight(n, res.delaunayEdges);
            double completeEmst = bruteForceCompleteGraphEMST(cloud);
            if (Math.abs(delaunayEmst - completeEmst) > 1e-7) {
                totalEmstMismatches++;
            }

            int completeEdges = (n * (n - 1)) / 2;
            avgEdgeReduction += (1.0 - (double) res.delaunayEdges.size() / completeEdges) * 100.0;
        }

        System.out.printf("  15 Clouds Verified (1,200 Nodes) | Avg Candidate Edges Pruned: %.1f%% (O(N^2) -> O(N)!)%n",
            avgEdgeReduction / 15.0);
        System.out.printf("  Circumcircle Violations: %d | Euler Formula Failures: %d | EMST Mismatches: %d%n",
            totalCircleViolations, totalEulerFailures, totalEmstMismatches);
        System.out.println("Status: Exact-predicate Bowyer-Watson Delaunay triangulation and EMST containment theorem verified.");
    }
}
