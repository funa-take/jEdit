/*
 * ImeSnapshot.java - Text position answered to the input method
 *
 * :tabSize=4:indentSize=4:noTabs=false:
 * :folding=explicit:collapseFolds=1:
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or any later version.
 *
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

import java.awt.Point;
import java.awt.Rectangle;
import java.lang.foreign.MemorySegment;

import static java.lang.foreign.ValueLayout.JAVA_INT;

/**
 * Immutable position of the composed text, in physical screen pixels.
 * It is built on the event dispatch thread and read by the thread which
 * receives the query of the input method.
 *
 * @param chars the top left corner of each character of the composed text,
 *	followed by the end of the text
 * @param lineHeight the height of the line
 * @param document the visible area of the text
 */
record ImeSnapshot(Point[] chars, int lineHeight, Rectangle document)
{
	/** The size of the IMECHARPOSITION structure of Windows. */
	static final int CHAR_POSITION_SIZE = 36;

	// {{{ create() method
	/**
	 * Converts positions in the user space of Java into physical pixels.
	 *
	 * @param screen the bounds of the screen which shows the text
	 * @param scaleX the horizontal scale of the screen
	 * @param scaleY the vertical scale of the screen
	 * @param charRects the location of each character
	 * @param visible the visible area of the text
	 */
	static ImeSnapshot create(Rectangle screen, double scaleX, double scaleY,
		Rectangle[] charRects, Rectangle visible)
	{
		Point[] chars = new Point[charRects.length];
		for(int i = 0; i < chars.length; i++)
		{
			chars[i] = toPhysical(screen, scaleX, scaleY,
				charRects[i].x, charRects[i].y);
		}
		Point topLeft = toPhysical(screen, scaleX, scaleY,
			visible.x, visible.y);
		Point bottomRight = toPhysical(screen, scaleX, scaleY,
			visible.x + visible.width, visible.y + visible.height);
		return new ImeSnapshot(chars,
			(int)Math.round(charRects[0].height * scaleY),
			new Rectangle(topLeft.x, topLeft.y,
				bottomRight.x - topLeft.x, bottomRight.y - topLeft.y));
	} // }}}

	// The origin of a screen is the same in both coordinate systems.
	private static Point toPhysical(Rectangle screen, double scaleX,
		double scaleY, int x, int y)
	{
		return new Point(
			screen.x + (int)Math.round((x - screen.x) * scaleX),
			screen.y + (int)Math.round((y - screen.y) * scaleY));
	}

	// {{{ writeCharPosition() method
	/**
	 * Fills an IMECHARPOSITION structure, whose dwSize and dwCharPos are
	 * set by the input method.
	 *
	 * @param target the structure
	 * @return false if the structure is too small
	 */
	boolean writeCharPosition(MemorySegment target)
	{
		if(target.byteSize() < CHAR_POSITION_SIZE
			|| target.get(JAVA_INT, 0) < CHAR_POSITION_SIZE)
		{
			return false;
		}
		int index = Math.min(Math.max(target.get(JAVA_INT, 4), 0),
			chars.length - 1);
		int[] values = {
			chars[index].x, chars[index].y, lineHeight,
			document.x, document.y,
			document.x + document.width, document.y + document.height
		};
		for(int i = 0; i < values.length; i++)
			target.set(JAVA_INT, 8 + i * 4L, values[i]);
		return true;
	} // }}}
}
