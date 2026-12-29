/*
 * SwingImeSupport.java - Position for the input method in Swing text fields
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

// {{{ Imports
import java.awt.Component;
import java.awt.GraphicsConfiguration;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.HierarchyBoundsListener;
import java.awt.event.HierarchyEvent;
import java.awt.event.InputMethodEvent;
import java.awt.event.InputMethodListener;
import java.awt.geom.AffineTransform;
import java.awt.im.InputMethodRequests;
import java.text.AttributedCharacterIterator;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.event.CaretListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import org.gjt.sp.util.Log;
// }}}

/**
 * Keeps the position of the composed text in the focused Swing text
 * component, such as the fields of dialogs. jEdit's TextArea is handled by
 * InputMethodSupport.
 */
final class SwingImeSupport
{
	private static SwingImeSupport instance;

	// The focused text component, or null.
	private JTextComponent target;
	private int composedLength;
	private boolean snapshotQueued;

	private final CaretListener caretListener = e -> queueSnapshotUpdate();

	private final InputMethodListener inputMethodListener = new InputMethodListener()
	{
		@Override
		public void inputMethodTextChanged(InputMethodEvent event)
		{
			AttributedCharacterIterator text = event.getText();
			composedLength = text == null ? 0
				: text.getEndIndex() - text.getBeginIndex()
					- event.getCommittedCharacterCount();
			// The document is changed after this.
			queueSnapshotUpdate();
		}

		@Override
		public void caretPositionChanged(InputMethodEvent event)
		{
			queueSnapshotUpdate();
		}
	};

	// Notified when the field is scrolled.
	private final ComponentListener componentListener = new ComponentAdapter()
	{
		@Override
		public void componentMoved(ComponentEvent e)
		{
			queueSnapshotUpdate();
		}

		@Override
		public void componentResized(ComponentEvent e)
		{
			queueSnapshotUpdate();
		}
	};

	// Notified when the window is moved.
	private final HierarchyBoundsListener boundsListener = new HierarchyBoundsListener()
	{
		@Override
		public void ancestorMoved(HierarchyEvent e)
		{
			queueSnapshotUpdate();
		}

		@Override
		public void ancestorResized(HierarchyEvent e)
		{
			queueSnapshotUpdate();
		}
	};

	private SwingImeSupport()
	{
	}

	// {{{ install() method
	/** Starts to follow the focus. Does nothing from the second call. */
	static void install()
	{
		if(instance != null)
			return;
		instance = new SwingImeSupport();
		KeyboardFocusManager manager =
			KeyboardFocusManager.getCurrentKeyboardFocusManager();
		manager.addPropertyChangeListener("focusOwner",
			e -> instance.focusChanged((Component)e.getNewValue()));
		instance.focusChanged(manager.getFocusOwner());
	} // }}}

	private void focusChanged(Component owner)
	{
		if(target != null)
		{
			target.removeCaretListener(caretListener);
			target.removeInputMethodListener(inputMethodListener);
			target.removeComponentListener(componentListener);
			target.removeHierarchyBoundsListener(boundsListener);
			target = null;
			InputMethodSupport.setCurrentSnapshot(null);
		}

		if(owner instanceof JTextComponent field)
		{
			target = field;
			composedLength = 0;
			field.addCaretListener(caretListener);
			field.addInputMethodListener(inputMethodListener);
			field.addComponentListener(componentListener);
			field.addHierarchyBoundsListener(boundsListener);
			queueSnapshotUpdate();
		}
	}

	private void queueSnapshotUpdate()
	{
		if(snapshotQueued)
			return;
		snapshotQueued = true;
		SwingUtilities.invokeLater(() ->
		{
			snapshotQueued = false;
			// The focus may have moved to a TextArea.
			if(target != null && target.hasFocus())
			{
				InputMethodSupport.setCurrentSnapshot(createSnapshot(target));
				WindowsImeBridge.hookFocusedWindow();
			}
		});
	}

	// Returns null if the input method is not used in the field.
	private ImeSnapshot createSnapshot(JTextComponent field)
	{
		InputMethodRequests requests = field.getInputMethodRequests();
		if(requests == null || field instanceof JPasswordField
			|| !field.isEditable() || !field.isShowing())
			return null;

		try
		{
			int insert = requests.getInsertPositionOffset();
			Point origin = field.getLocationOnScreen();
			Rectangle[] charRects = new Rectangle[composedLength + 1];
			for(int i = 0; i < charRects.length; i++)
			{
				Rectangle r = field.modelToView2D(insert + i).getBounds();
				r.translate(origin.x, origin.y);
				charRects[i] = r;
			}
			Rectangle visible = field.getVisibleRect();
			visible.translate(origin.x, origin.y);

			GraphicsConfiguration gc = field.getGraphicsConfiguration();
			AffineTransform scale = gc.getDefaultTransform();
			return ImeSnapshot.create(gc.getBounds(), scale.getScaleX(),
				scale.getScaleY(), charRects, visible);
		}
		catch(BadLocationException e)
		{
			Log.log(Log.DEBUG, this, e);
			return null;
		}
	}
}
