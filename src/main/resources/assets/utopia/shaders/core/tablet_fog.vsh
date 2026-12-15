#version 150
in vec3 Position;
in vec2 UV0;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 Radar;
out vec2 uv;
out vec2 offsetBlocks;
out vec2 patchCoord;
flat out int reveal;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // Extra quads sample the same map, with local UVs measuring distance to a waypoint.
    reveal = Position.z > 0.5 ? 1 : 0;
    patchCoord = UV0;
    uv = gl_Position.xy * 0.5 + 0.5;
    offsetBlocks = (Position.xy - Radar.xy) / Radar.z;
}
