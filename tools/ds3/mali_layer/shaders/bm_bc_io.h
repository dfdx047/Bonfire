// SPDX-License-Identifier: GPL-3.0-or-later
// Bonfire: input/output of the BC decoders in VkLayer_bonfire_mali. The Granite decoders (MIT, see the
// files' own notices) read the blocks from a utexture2D and take their size in push constants; here the
// blocks come straight from the vkCmdCopyBufferToImage source buffer (an SSBO) and the parameters from a
// UBO, so the application's push constants are never touched. Output: one mip of the image, as an array.
#ifndef BM_BC_IO_H
#define BM_BC_IO_H
layout(std430, set = 0, binding = 1) readonly buffer BmBlocks { uint words[]; } bm_in;
layout(std140, set = 0, binding = 2) uniform Registers {
    ivec2 resolution;   // region extent in texels
    ivec2 offset;       // region offset in the mip, texels
    uint base_word;     // first block of the region in bm_in.words
    uint row_blocks;    // blocks per buffer row
    uint layer_blocks;  // blocks per layer (or 3D slice)
    uint block_words;   // 2 (BC1/BC4) or 4
    uint first_layer;   // first array layer written
} registers;

uvec4 bm_fetch_block(ivec2 tile) {
    uint b = registers.base_word +
             (gl_WorkGroupID.z * registers.layer_blocks + uint(tile.y) * registers.row_blocks + uint(tile.x)) *
                 registers.block_words;
    if (registers.block_words == 2u) return uvec4(bm_in.words[b], bm_in.words[b + 1u], 0u, 0u);
    return uvec4(bm_in.words[b], bm_in.words[b + 1u], bm_in.words[b + 2u], bm_in.words[b + 3u]);
}
ivec3 bm_out_coord(ivec2 coord) {
    return ivec3(coord + registers.offset, int(registers.first_layer + gl_WorkGroupID.z));
}
#endif
