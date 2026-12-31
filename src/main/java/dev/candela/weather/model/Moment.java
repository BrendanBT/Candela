package dev.candela.weather.model;

/** When: the game and day times in ticks, and the game's rain and thunder levels then. */
public record Moment(long gameTime, long dayTime, float rain, float thunder) {
}
