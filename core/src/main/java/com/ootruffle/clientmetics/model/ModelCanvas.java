package com.ootruffle.clientmetics.model;

/**
 * Where {@link GeoModel}s and {@link ObjModel}s are drawn: a matrix stack and the calls that put
 * their geometry on screen. The models only describe themselves; each Minecraft version draws them
 * its own way (display lists on 1.8.9, a vertex consumer per frame on modern versions).
 * <p>
 * Units and axes are whatever the caller has set up: the models are in pixels, and the caller
 * scales by 1/16.
 */
public interface ModelCanvas {

    void push();

    void pop();

    void translate(float x, float y, float z);

    /** Turns by {@code degrees} about the axis ({@code x}, {@code y}, {@code z}). */
    void rotate(float degrees, float x, float y, float z);

    void scale(float x, float y, float z);

    /** Draws a bone's quads (see {@link GeoModel.Bone#quads}) with the current matrix. */
    void quads(GeoModel.Bone bone);

    /** Draws an OBJ's triangles (see {@link ObjModel#vertices}) with the current matrix. */
    void triangles(ObjModel model);

    /**
     * Frees whatever this canvas keeps for a bone or model ({@link GeoModel.Bone#baked},
     * {@link ObjModel#baked}). Render thread.
     */
    void free(Object baked);

}
