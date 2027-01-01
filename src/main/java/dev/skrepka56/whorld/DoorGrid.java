package dev.skrepka56.whorld;

/** Nine separated landing pads per chunk. Chunks follow a square spiral from (0,0). */
final class DoorGrid {
    private DoorGrid() {}
    static final int WIDTH = 10_000;
    static final int MAX_SLOTS = 9 * 623 * 623;
    private static final int[] OFFSETS = {8, 3, 13};

    record Column(int x, int z) {}

    static Column column(int slot) {
        if (slot < 0 || slot >= MAX_SLOTS) throw new IllegalArgumentException("Invalid door slot " + slot);
        int n = slot / 9;
        int x = 0, z = 0;
        if (n > 0) {
            int ring = (int) Math.ceil((Math.sqrt(n + 1.0) - 1) / 2);
            int side = 2 * ring;
            int k = n - (side - 1) * (side - 1);
            int edge = k / side;
            int step = k % side + 1;
            x = switch (edge) {
                case 0 -> ring;
                case 1 -> ring - step;
                case 2 -> -ring;
                default -> step - ring;
            };
            z = switch (edge) {
                case 0 -> step - ring;
                case 1 -> ring;
                case 2 -> ring - step;
                default -> -ring;
            };
        }
        return new Column(x * 16 + OFFSETS[slot % 3], z * 16 + OFFSETS[slot / 3 % 3]);
    }
}
