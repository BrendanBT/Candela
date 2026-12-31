// Sunlit air right in front of the camera counts for little, and its share grows with distance. Otherwise stepping out of
// a shadow would cover the whole screen with haze at once.
const float AIR_START = 8.0;

float air_weight(float t) {
    return t / (t + AIR_START);
}

// Sum of the weight over all air up to t blocks away.
float air_amount(float t) {
    return t - AIR_START * log(1.0 + t / AIR_START);
}
