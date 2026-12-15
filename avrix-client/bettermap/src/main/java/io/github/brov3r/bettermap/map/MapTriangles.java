package io.github.brov3r.bettermap.map;

import io.github.brov3r.bettermap.map.MapScene.Point;

import java.util.Arrays;
import java.util.List;
import org.lwjgl.util.glu.GLU;
import org.lwjgl.util.glu.GLUtessellator;
import org.lwjgl.util.glu.GLUtessellatorCallbackAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Triangulates simple map polygons with the pure-Java LWJGL GLU tessellator.
 */
final class MapTriangles {
    private static final Logger LOGGER = LoggerFactory.getLogger(MapTriangles.class);
    private static final int GL_TRIANGLES = 4;
    private static final int INITIAL_INDEX_CAPACITY = 32;

    /**
     * Prevents instantiation of this utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private MapTriangles() {
        throw new UnsupportedOperationException("MapTriangles is a utility class and cannot be instantiated.");
    }

    /**
     * Triangulates a simple finite polygon ring without a repeated closing vertex.
     *
     * @param points polygon vertices in order, without a repeated closing vertex
     * @return flat triples of indices into {@code points}, or an empty array when the ring is invalid,
     *         self-intersecting or cannot be tessellated and the caller must use its fallback
     */
    static int[] triangulate(List<Point> points) {
        if (!WorldGeometry.isValidPolygon(points)) {
            return new int[0];
        }
        GLUtessellator tessellator = GLU.gluNewTess();
        if (tessellator == null) {
            return new int[0];
        }
        try {
            TriangleCollector collector = new TriangleCollector(points.size());
            tessellator.gluTessCallback(GLU.GLU_TESS_BEGIN, collector);
            tessellator.gluTessCallback(GLU.GLU_TESS_VERTEX, collector);
            tessellator.gluTessCallback(GLU.GLU_TESS_END, collector);
            tessellator.gluTessCallback(GLU.GLU_TESS_ERROR, collector);
            tessellator.gluTessCallback(GLU.GLU_TESS_EDGE_FLAG, collector);
            tessellator.gluTessNormal(0.0, 0.0, 1.0);
            tessellator.gluTessBeginPolygon(null);
            tessellator.gluTessBeginContour();
            double[] vertex = new double[3];
            for (int i = 0; i < points.size(); i++) {
                Point point = points.get(i);
                vertex[0] = point.x();
                vertex[1] = point.y();
                vertex[2] = 0.0;
                tessellator.gluTessVertex(vertex, 0, Integer.valueOf(i));
            }
            tessellator.gluTessEndContour();
            tessellator.gluTessEndPolygon();
            return collector.result();
        } catch (RuntimeException exception) {
            LOGGER.debug("Polygon triangulation failed, using fallback", exception);
            return new int[0];
        } finally {
            tessellator.gluDeleteTess();
        }
    }

    /**
     * Collects triangle vertex indices produced by GLU callbacks.
     */
    private static final class TriangleCollector extends GLUtessellatorCallbackAdapter {
        private final int vertexCount;
        private int[] indices = new int[INITIAL_INDEX_CAPACITY];
        private int size;
        private int primitiveStart;
        private boolean insidePrimitive;
        private boolean failed;

        /**
         * Creates a collector for a polygon with the given number of vertices.
         *
         * @param vertexCount number of source polygon vertices
         */
        TriangleCollector(int vertexCount) {
            this.vertexCount = vertexCount;
        }

        /**
         * Starts a primitive and accepts only independent triangle lists.
         *
         * @param type primitive type emitted by GLU
         */
        @Override
        public void begin(int type) {
            if (type != GL_TRIANGLES || insidePrimitive) {
                failed = true;
                return;
            }
            primitiveStart = size;
            insidePrimitive = true;
        }

        /**
         * Appends one source vertex index of the current triangle list.
         *
         * @param vertexData source vertex index passed to the tessellator
         */
        @Override
        public void vertex(Object vertexData) {
            if (failed) {
                return;
            }
            if (!insidePrimitive || !(vertexData instanceof Integer index)
                    || index < 0 || index >= vertexCount) {
                failed = true;
                return;
            }
            if (size == indices.length) {
                indices = Arrays.copyOf(indices, indices.length * 2);
            }
            indices[size++] = index;
        }

        /**
         * Finishes the current primitive and rejects incomplete triangles.
         */
        @Override
        public void end() {
            if (!insidePrimitive || (size - primitiveStart) % 3 != 0) {
                failed = true;
            }
            insidePrimitive = false;
        }

        /**
         * Marks the tessellation as failed.
         *
         * @param errnum GLU error code
         */
        @Override
        public void error(int errnum) {
            failed = true;
        }

        /**
         * Returns the collected triangle indices or an empty array when tessellation failed.
         *
         * @return flat triangle index triples, or an empty array
         */
        int[] result() {
            if (failed || insidePrimitive || size == 0 || size % 3 != 0) {
                return new int[0];
            }
            return Arrays.copyOf(indices, size);
        }
    }
}
