package net.tfminecraft.vehicleframework.tracks;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TrackDamageTest {
	@TempDir Path folder;

	private TrackSpline line(int size) {
		return TrackSpline.fromPoints(UUID.randomUUID(), "world", false,
				IntStream.range(0, size).mapToObj(i -> new double[] {0, 64, i}).toList());
	}

	@Test
	void extensionAndSplitPreserveTheDamagedRun() throws Exception {
		TrackRegistry registry = new TrackRegistry(folder.toFile());
		TrackSpline rail = line(50);
		for (int edge = 10; edge < 31; edge++) {
			rail = rail.withSegment(edge, new TrackSegment(edge, true, 0.25));
		}
		registry.replace(rail);
		TrackSpline extended = registry.lay("world", 0, 64, 49, 0, 64, 134).spline();
		assertEquals(135, extended.getSamples().size());
		for (int i = 0; i < extended.edgeCount(); i++) {
			assertEquals(i >= 10 && i < 31, extended.segment(i).broken);
		}
		DigResult split = registry.digAt(extended, 20);
		assertTrue(split.kept.segment(18).broken);
		assertTrue(split.tail.segment(0).broken);
		assertEquals(0.25, split.tail.segment(9).health);
		assertFalse(split.tail.segment(10).broken);
		registry.loadFromDisk();
		assertTrue(registry.get(split.tail.getId()).orElseThrow().segment(9).broken);
	}

	@Test
	void reversedAndPrependedEdgesKeepTheirOwnState() {
		TrackSpline old = line(10).withSegment(2, new TrackSegment(2, true, 0.3));
		TrackSpline joined = line(30).retain(old, 0, 20, 9, true);
		assertTrue(joined.segment(26).broken);
		assertEquals(0.3, joined.segment(26).health);
		TrackSpline extended = line(15).extendFrom(old, true);
		assertTrue(extended.segment(7).broken);
		TrackRegistry registry = new TrackRegistry(folder.toFile());
		registry.replace(extended);
		registry.persistPoints(extended.getId(), extended.xyz().subList(4, 15), true);
		assertTrue(registry.get(extended.getId()).orElseThrow().segment(3).broken);
	}

	@Test
	void cannotRestartIntoABreakButCanBackAway() {
		TrackSpline rail = line(12).withSegment(5, new TrackSegment(5, true, 0));
		assertTrue(rail.advance(5, 1).stoppedAtBreak);
		assertTrue(rail.advance(6, -1).stoppedAtBreak);
		assertTrue(rail.advance(5.5, 10).stoppedAtBreak);
		assertEquals(5.5, rail.advance(5.5, -1).s);
		assertFalse(rail.advance(5, -1).stoppedAtBreak);
		assertFalse(rail.advance(6, 1).stoppedAtBreak);
		TrackRegistry registry = new TrackRegistry(folder.toFile());
		registry.replace(rail);
		TrainRoute route = new TrainRoute(registry, java.util.Map.of());
		TrainRoute.Position at = new TrainRoute.Position(rail.getId(), 8, 1);
		assertTrue(route.damagedUnder(at, 1, 4));
		assertFalse(route.damagedUnder(at, 1, 2));
		TrackSpline loop = line(4).promotedLoop(3).withSegment(3, new TrackSegment(3, true, 0));
		assertTrue(loop.advance(0, -1).stoppedAtBreak);
		assertFalse(loop.advance(0, 1).stoppedAtBreak);
	}

	@Test
	void activeWorkAndClosedLoopsAreNotExtendable() {
		TrackRegistry registry = new TrackRegistry(folder.toFile());
		TrackSpline line = registry.replace(line(30));
		try (var animator = org.mockito.Mockito.mockStatic(TrackBuildAnimator.class)) {
			animator.when(() -> TrackBuildAnimator.isBuilding(line.getId())).thenReturn(true);
			assertThrows(TrackLayException.class, () -> registry.lay("world", 0,64,29, 0,64,49));
			assertThrows(TrackLayException.class, () -> registry.layBranch(line.getId(), 15, 1, "world", null, 5,64,40));
		}
		registry.replace(line.promotedLoop(30));
		assertTrue(registry.findEnd("world", 0, 64, 29).isEmpty());
	}

	@Test
	void legacyPartialSegmentListAndZeroLengthLoopEdge() {
		TrackSpline open = line(4);
		TrackSpline partial = new TrackSpline(open.getId(), "world", false, open.getSamples(), List.of());
		assertFalse(partial.segment(2).broken);
		TrackSpline loop = TrackSpline.fromPoints(UUID.randomUUID(), "world", true,
				List.of(new double[]{0,64,0}, new double[]{0,64,1}, new double[]{0,64,0}));
		assertFalse(loop.withSegment(2, loop.segment(2).withBroken(true)).advance(0, 1).stoppedAtBreak);
	}

	@Test
	void automaticSeamCannotPayOutAnUnpaidPiece() {
		TrackSpline loop = line(4).promotedLoop(3);
		TrackSegment seam = TrackSpline.fromJson(loop.toJson()).segment(3);
		assertTrue(seam.withBroken(true).unpaidClosure);
		assertFalse(seam.withBroken(true).withBroken(false).unpaidClosure);
		assertFalse(loop.segment(0).unpaidClosure);
	}
}
