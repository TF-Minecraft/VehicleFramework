package net.tfminecraft.vehicleframework.tracks;

import java.util.List;

import net.tfminecraft.tlibs.feedback.Message;

/** Why track was not laid, in words for the player. */
public final class TrackLayException extends Exception {
	private final transient Message message;
	public final Integer blockX;
	public final Integer blockY;
	public final Integer blockZ;
	/** Every block in the way of trains, when that is why the track was refused. */
	public final List<TrainBlockCollision.Obstruction> inTrainSpace;

	public TrackLayException(Message message) {
		this(message, null, null, null);
	}

	public TrackLayException(Message message, int x, int y, int z) {
		this(message, Integer.valueOf(x), Integer.valueOf(y), Integer.valueOf(z));
	}

	public TrackLayException(Message message, List<TrainBlockCollision.Obstruction> inTrainSpace) {
		this(message, inTrainSpace.get(0).x(), inTrainSpace.get(0).y(), inTrainSpace.get(0).z(),
				List.copyOf(inTrainSpace));
	}

	private TrackLayException(Message message, Integer x, Integer y, Integer z) {
		this(message, x, y, z, List.of());
	}

	private TrackLayException(Message message, Integer x, Integer y, Integer z,
			List<TrainBlockCollision.Obstruction> inTrainSpace) {
		this.message = message;
		this.blockX = x;
		this.blockY = y;
		this.blockZ = z;
		this.inTrainSpace = inTrainSpace;
	}

	/** The refusal to show the player. */
	public Message message() {
		return message;
	}

	/** The same without colours, for the log. */
	@Override
	public String getMessage() {
		return message.plain();
	}

	public boolean hasBlock() {
		return blockX != null && blockY != null && blockZ != null;
	}
}
