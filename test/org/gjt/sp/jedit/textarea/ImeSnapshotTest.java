/*
 * jEdit - Programmer's Text Editor
 * :tabSize=8:indentSize=8:noTabs=false:
 * :folding=explicit:collapseFolds=1:
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 59 Temple Place - Suite 330, Boston, MA  02111-1307, USA.
 */

package org.gjt.sp.jedit.textarea;

import org.junit.Test;

import java.awt.Point;
import java.awt.Rectangle;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import static java.lang.foreign.ValueLayout.JAVA_INT;
import static org.junit.Assert.*;

public class ImeSnapshotTest
{
	private static final Rectangle[] CHARS = {
		new Rectangle(100, 200, 0, 20), new Rectangle(116, 200, 0, 20)
	};
	private static final Rectangle VISIBLE = new Rectangle(10, 40, 400, 300);

	@Test
	public void createWithoutScale()
	{
		ImeSnapshot s = ImeSnapshot.create(
			new Rectangle(0, 0, 1920, 1080), 1, 1, CHARS, VISIBLE);
		assertArrayEquals(new Point[] {new Point(100, 200), new Point(116, 200)},
			s.chars());
		assertEquals(20, s.lineHeight());
		assertEquals(VISIBLE, s.document());
	}

	@Test
	public void createScalesFromTheOriginOfTheScreen()
	{
		// The second screen, at 150%
		ImeSnapshot s = ImeSnapshot.create(new Rectangle(1920, 0, 1280, 720),
			1.5, 1.5, new Rectangle[] {new Rectangle(2020, 200, 0, 20)},
			new Rectangle(1930, 40, 400, 300));
		assertEquals(new Point(2070, 300), s.chars()[0]);
		assertEquals(30, s.lineHeight());
		assertEquals(new Rectangle(1935, 60, 600, 450), s.document());
	}

	@Test
	public void writeCharPosition()
	{
		try(Arena arena = Arena.ofConfined())
		{
			MemorySegment target = charPosition(arena, ImeSnapshot.CHAR_POSITION_SIZE, 1);
			assertTrue(snapshot().writeCharPosition(target));
			int[] expected = {36, 1, 116, 200, 20, 10, 40, 410, 340};
			assertArrayEquals(expected, target.toArray(JAVA_INT));
		}
	}

	@Test
	public void writeCharPositionClampsTheIndex()
	{
		try(Arena arena = Arena.ofConfined())
		{
			MemorySegment target = charPosition(arena, ImeSnapshot.CHAR_POSITION_SIZE, 9);
			assertTrue(snapshot().writeCharPosition(target));
			assertEquals(116, target.get(JAVA_INT, 8));

			// dwCharPos is unsigned
			target = charPosition(arena, ImeSnapshot.CHAR_POSITION_SIZE, -1);
			assertTrue(snapshot().writeCharPosition(target));
			assertEquals(100, target.get(JAVA_INT, 8));
		}
	}

	@Test
	public void writeCharPositionRejectsSmallStructure()
	{
		try(Arena arena = Arena.ofConfined())
		{
			MemorySegment target = charPosition(arena, 32, 0);
			assertFalse(snapshot().writeCharPosition(target));
			assertEquals(0, target.get(JAVA_INT, 8));
		}
	}

	@Test
	public void bridgeAnswersOnlyCharPosition()
	{
		try(Arena arena = Arena.ofConfined())
		{
			MemorySegment target = charPosition(arena, ImeSnapshot.CHAR_POSITION_SIZE, 1);
			long lParam = target.address();
			// IMR_DOCUMENTFEED
			assertFalse(WindowsImeBridge.answer(snapshot(), 7, lParam));
			assertFalse(WindowsImeBridge.answer(null, 6, lParam));
			assertFalse(WindowsImeBridge.answer(snapshot(), 6, 0));
			assertEquals(0, target.get(JAVA_INT, 8));
			// IMR_QUERYCHARPOSITION
			assertTrue(WindowsImeBridge.answer(snapshot(), 6, lParam));
			assertEquals(116, target.get(JAVA_INT, 8));
		}
	}

	private static ImeSnapshot snapshot()
	{
		return ImeSnapshot.create(
			new Rectangle(0, 0, 1920, 1080), 1, 1, CHARS, VISIBLE);
	}

	private static MemorySegment charPosition(Arena arena, int size, int index)
	{
		MemorySegment target = arena.allocate(ImeSnapshot.CHAR_POSITION_SIZE, 4);
		target.set(JAVA_INT, 0, size);
		target.set(JAVA_INT, 4, index);
		return target;
	}
}
