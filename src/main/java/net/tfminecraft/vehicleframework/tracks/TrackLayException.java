package net.tfminecraft.vehicleframework.tracks;

import java.util.List;

import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.vehicleframework.util.Texts.Refusal;

/** Why track was not laid: {@link #message()} for the player, {@link #getMessage()} for the log. */
public final class TrackLayException extends Exception {
	private final transient Message message;
	public final Integer blockX;
	public final Integer blockY;
	public final Integer blockZ;
	/** Every block in the way of trains, when that is why the track was refused. */
	public final List<TrainBlockCollision.Obstruction> inTrainSpace;

	public TrackLayException(Refusal refusal) {
		this(refusal, null, null, null);
	}

	public TrackLayException(Refusal refusal, int x, int y, int z) {
		this(refusal, Integer.valueOf(x), Integer.valueOf(y), Integer.valueOf(z));
	}

	public TrackLayException(Refusal refusal, List<TrainBlockCollision.Obstruction> inTrainSpace) {
		this(refusal, inTrainSpace.get(0).x(), inTrainSpace.get(0).y(), inTrainSpace.get(0).z(),
				List.copyOf(inTrainSpace));
	}

	private TrackLayException(Refusal refusal, Integer x, Integer y, Integer z) {
		this(refusal, x, y, z, List.of());
	}

	private TrackLayException(Refusal refusal, Integer x, Integer y, Integer z,
			List<TrainBlockCollision.Obstruction> inTrainSpace) {
		super(refusal.logged());
		this.message = refusal.shown();
		this.blockX = x;
		this.blockY = y;
		this.blockZ = z;
		this.inTrainSpace = inTrainSpace;
	}

	/** The refusal to show the player. */
	public Message message() {
		return message;
	}

	public boolean hasBlock() {
		return blockX != null && blockY != null && blockZ != null;
	}
}
