package dev.candela.weather.model;

/** What age does to a cell: birth, growth, towering, anvil, spreading, tearing, breaking apart and fading. */
final class Life {
	private Life() {
	}

	/** Shapes a cell from its age and the size it can reach. {@code parcel} holds its ceiling. */
	static void shape(CellState cell, Parcel parcel, double baseMetres, double radius, double vigour) {
		double a = cell.age;
		double depth = parcel.top - baseMetres;
		// Deep clouds climb for longer than shallow ones.
		double growth = 0.15 + 0.85 * Curves.smooth(0.02, 0.3 + 0.15 * Curves.smooth(1800, 3200, depth), a);
		double collapse = 1 - 0.55 * Curves.smooth(0.65, 1, a);
		double spread = parcel.lidded * Curves.smooth(0.35, 0.8, a);
		double top = baseMetres + depth * growth * collapse * (1 - 0.4 * spread);
		cell.radius = radius * (0.35 + 0.65 * Curves.smooth(0, 0.3, a)) * (1 + 0.8 * spread);
		cell.baseY = Heights.blocks(baseMetres);
		cell.topY = Math.max(cell.baseY + 6, Heights.blocks(top));
		cell.density = vigour * Curves.smooth(0, 0.12, a) * (1 - Curves.smooth(0.8, 1, a));
		cell.erosion = Curves.smooth(0.5, 1, a);
		cell.flat = parcel.lidded + parcel.tropopause > 0.5;
		anvil(cell, parcel, depth, radius, vigour);
		family(cell, top - baseMetres, spread);
	}

	private static void anvil(CellState cell, Parcel parcel, double depth, double radius, double vigour) {
		double a = cell.age;
		double reached = parcel.tropopause * Curves.smooth(3000, 4500, depth);
		if (reached <= 0) {
			cell.anvilDensity = 0;
			cell.anvilRadius = 0;
			return;
		}
		cell.anvilDensity = reached * vigour * Curves.smooth(0.3, 0.5, a) * (1 - Curves.smooth(0.85, 1, a));
		cell.anvilRadius = radius * (1 + 1.6 * Curves.smooth(0.35, 0.85, a));
		cell.anvilTopY = Heights.blocks(parcel.top);
		cell.anvilBaseY = Heights.blocks(parcel.top - 1100);
	}

	private static void family(CellState cell, double depth, double spread) {
		if (spread > 0.5) cell.kind = Kind.STRATOCUMULUS;
		else if (cell.anvilDensity > 0.05 || depth > 4200) cell.kind = Kind.CUMULONIMBUS;
		else if (depth > 1500) cell.kind = Kind.CUMULUS_CONGESTUS;
		else cell.kind = depth > 550 ? Kind.CUMULUS_MEDIOCRIS : Kind.CUMULUS_HUMILIS;
	}
}
