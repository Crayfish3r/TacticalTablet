#version 150
uniform sampler2D Sampler0;
in vec2 uv;
in vec2 offsetBlocks;
in vec2 patchCoord;
flat in int reveal;
out vec4 fragColor;

void main() {
    float chunks = length(offsetBlocks) / 16.0;
    vec3 rgb = texture(Sampler0, uv).rgb;
    float gray = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
    if (reveal != 0) {
        float fade = (1.0 - smoothstep(0.35, 1.0, length(patchCoord))) * smoothstep(12.0, 14.0, chunks);
        fragColor = vec4(vec3(gray * 0.57), fade);
        return;
    }
    vec3 faded = mix(rgb, vec3(gray * 0.57), smoothstep(8.0, 10.0, chunks));
    fragColor = vec4(faded * (1.0 - smoothstep(12.0, 14.0, chunks)), 1.0);
}
