package dev.candela.weather.cave;

/**
 * One opening of a roofed space: centre in blocks, area in square blocks, unit direction inward (zero if its parts face
 * each other, as round an eave) and height in blocks.
 */
public record CaveOpening(float x, float y, float z, int area, float inX, float inY, float inZ, int height) {
}
