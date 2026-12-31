package dev.candela.weather.feed;

import dev.candela.weather.model.Outlook;

/**
 * The log's newest copy, for a builder that is made once. Read by one thread. Each {@link #count} takes the newest and
 * the reads that follow stay with it, so an index below the count is always valid.
 */
final class LiveOutlook implements Outlook {
	private final SwitchLog log;
	private Outlook held = Outlook.UNKNOWN;

	LiveOutlook(SwitchLog log) {
		this.log = log;
	}

	@Override
	public int count() {
		held = log.outlook();
		return held.count();
	}

	@Override
	public long time(int index) {
		return held.time(index);
	}

	@Override
	public boolean raining(int index) {
		return held.raining(index);
	}

	@Override
	public boolean thundering(int index) {
		return held.thundering(index);
	}
}
