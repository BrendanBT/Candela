package dev.candela.debug;

import dev.candela.Candela;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The one thread the debug views read the simulation on: the first asks can take seconds. */
final class Reader {
	private static final ExecutorService thread = Executors.newSingleThreadExecutor(job -> {
		Thread made = new Thread(job, "Candela debug views");
		made.setDaemon(true);
		made.setPriority(Thread.MIN_PRIORITY);
		return made;
	});
	private static boolean failed;

	private Reader() {
	}

	static void run(Runnable job, Runnable onFailure) {
		thread.execute(() -> {
			try {
				job.run();
			} catch (RuntimeException e) {
				if (!failed) Candela.LOGGER.warn("A weather view failed", e);
				failed = true;
				onFailure.run();
			}
		});
	}
}
