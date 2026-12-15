package net.tfminecraft.vehicleframework.tracks;

public final class TrackSegment {
	public final int fromIndex;
	public final boolean broken;
	public final double health;

	// An automatic loop closure didn't cost a piece. It cannot yield one until repaired.
	final boolean unpaidClosure;

	public TrackSegment(int fromIndex, boolean broken, double health) {
		this(fromIndex, broken, health, false);
	}

	TrackSegment(int fromIndex, boolean broken, double health, boolean unpaidClosure) {
		this.unpaidClosure = unpaidClosure;
		this.fromIndex = fromIndex;
		this.broken = broken;
		this.health = health;
	}

	public TrackSegment withBroken(boolean broken) {
		return new TrackSegment(fromIndex, broken, health, broken && unpaidClosure);
	}
}
