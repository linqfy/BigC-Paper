#version 330

// BigCasares acid rain weather layer: sent to a player only while an acid storm falls on their world, and taken
// away when it ends. The fog turns toxic green: the distance fog itself (so far terrain melts into a green sky with
// no dark seam at the horizon) and a light haze that starts a few blocks away.

layout(std140) uniform Fog {
    vec4 FogColor;
    float FogEnvironmentalStart;
    float FogEnvironmentalEnd;
    float FogRenderDistanceStart;
    float FogRenderDistanceEnd;
    float FogSkyEnd;
    float FogCloudsEnd;
};

float linear_fog_value(float vertexDistance, float fogStart, float fogEnd) {
    if (vertexDistance <= fogStart) {
        return 0.0;
    } else if (vertexDistance >= fogEnd) {
        return 1.0;
    }

    return (vertexDistance - fogStart) / (fogEnd - fogStart);
}

float total_fog_value(float sphericalVertexDistance, float cylindricalVertexDistance, float environmentalStart, float environmantalEnd, float renderDistanceStart, float renderDistanceEnd) {
    return max(linear_fog_value(sphericalVertexDistance, environmentalStart, environmantalEnd), linear_fog_value(cylindricalVertexDistance, renderDistanceStart, renderDistanceEnd));
}

// The toxic green for this fog colour: as bright as the day (or night) makes the fog.
vec3 acid_fog_colour(vec3 fogColor) {
    float light = dot(fogColor, vec3(0.2126, 0.7152, 0.0722));
    vec3 acid = vec3(0.36, 0.62, 0.14) * (0.35 + 0.9 * light);
    return mix(fogColor, acid, 0.78);
}

vec4 apply_fog(vec4 inColor, float sphericalVertexDistance, float cylindricalVertexDistance, float environmentalStart, float environmantalEnd, float renderDistanceStart, float renderDistanceEnd, vec4 fogColor) {
    float fogValue = total_fog_value(sphericalVertexDistance, cylindricalVertexDistance, environmentalStart, environmantalEnd, renderDistanceStart, renderDistanceEnd);
    // Passes without fog (the HUD) have a clear fog colour; dense close fog (water, lava, blindness, powder snow)
    // keeps its own colour.
    float toxic = fogColor.a * smoothstep(10.0, 24.0, environmantalEnd);
    vec3 green = mix(fogColor.rgb, acid_fog_colour(fogColor.rgb), toxic);
    float haze = smoothstep(6.0, 56.0, sphericalVertexDistance) * 0.42 * toxic;
    vec3 scene = mix(inColor.rgb, green, max(fogValue * fogColor.a, haze));
    return vec4(scene, inColor.a);
}

float fog_spherical_distance(vec3 pos) {
    return length(pos);
}

float fog_cylindrical_distance(vec3 pos) {
    float distXZ = length(pos.xz);
    float distY = abs(pos.y);
    return max(distXZ, distY);
}
