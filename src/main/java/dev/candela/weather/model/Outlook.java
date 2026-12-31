package dev.candela.weather.model;

/**
 * The switches of the game's weather, oldest first: any that have passed and are still known, then those to come. An
 * unknown outlook (a server that does not tell) leaves only the game's rain and thunder levels.
 */
public interface Outlook {
	Outlook UNKNOWN = new Outlook() {
		@Override
		public int count() {
			return 0;
		}

		@Override
		public long time(int index) {
			throw new IndexOutOfBoundsException(index);
		}

		@Override
		public boolean raining(int index) {
			throw new IndexOutOfBoundsException(index);
		}

		@Override
		public boolean thundering(int index) {
			throw new IndexOutOfBoundsException(index);
		}
	};

	int count();

	/** The game time of one switch. */
	long time(int index);

	/** The switches from that time on. */
	boolean raining(int index);

	boolean thundering(int index);
}
