/*
 * WindowsImeBridge.java - Answers the queries of the input method of Windows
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
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.gjt.sp.util.Log;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
// }}}

/**
 * The AWT of Java does not tell the input method of Windows where the
 * composed text is. This class replaces the window procedure of the focused
 * window to answer IMR_QUERYCHARPOSITION. Every other message is passed to
 * the original procedure.
 * <p>
 * Handles and pointers are passed as long, so this supports 64 bit Windows
 * only.
 */
final class WindowsImeBridge
{
	private static final int WM_NCDESTROY = 0x0082;
	private static final int WM_IME_REQUEST = 0x0288;
	private static final int IMR_QUERYCHARPOSITION = 6;
	private static final int GWLP_WNDPROC = -4;
	// GUITHREADINFO
	private static final int THREAD_INFO_SIZE = 72;
	private static final int THREAD_INFO_FOCUS = 16;

	// The original procedure of each replaced window.
	private static final Map<Long, Long> originalProcs = new ConcurrentHashMap<>();

	private static MethodHandle getForegroundWindow;
	private static MethodHandle getWindowThreadProcessId;
	private static MethodHandle getGUIThreadInfo;
	private static MethodHandle getWindowLongPtr;
	private static MethodHandle setWindowLongPtr;
	private static MethodHandle callWindowProc;
	private static MethodHandle defWindowProc;
	private static MemorySegment wndProcStub;
	// Set when this is not available.
	private static boolean disabled;

	private WindowsImeBridge()
	{
	}

	// {{{ hookFocusedWindow() method
	/**
	 * Replaces the procedure of the window which has the keyboard focus,
	 * if this application is in the foreground. Does nothing for a window
	 * which is already replaced.
	 */
	static synchronized void hookFocusedWindow()
	{
		if(disabled)
			return;
		try
		{
			if(wndProcStub == null)
			{
				link(SymbolLookup.libraryLookup("user32", Arena.global()));
				Runtime.getRuntime().addShutdownHook(
					new Thread(WindowsImeBridge::unhookAll));
			}
			long window = focusedWindow();
			if(window != 0)
				hook(window);
		}
		catch(Throwable t)
		{
			disabled = true;
			Log.log(Log.ERROR, WindowsImeBridge.class,
				"The position is not told to the input method", t);
		}
	} // }}}

	// {{{ link() method
	static synchronized void link(SymbolLookup user32) throws Exception
	{
		Linker linker = Linker.nativeLinker();
		getForegroundWindow = linker.downcallHandle(
			user32.find("GetForegroundWindow").orElseThrow(),
			FunctionDescriptor.of(JAVA_LONG));
		getWindowThreadProcessId = linker.downcallHandle(
			user32.find("GetWindowThreadProcessId").orElseThrow(),
			FunctionDescriptor.of(JAVA_INT, JAVA_LONG, ADDRESS));
		getGUIThreadInfo = linker.downcallHandle(
			user32.find("GetGUIThreadInfo").orElseThrow(),
			FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS));
		getWindowLongPtr = linker.downcallHandle(
			user32.find("GetWindowLongPtrW").orElseThrow(),
			FunctionDescriptor.of(JAVA_LONG, JAVA_LONG, JAVA_INT));
		setWindowLongPtr = linker.downcallHandle(
			user32.find("SetWindowLongPtrW").orElseThrow(),
			FunctionDescriptor.of(JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_LONG));
		callWindowProc = linker.downcallHandle(
			user32.find("CallWindowProcW").orElseThrow(),
			FunctionDescriptor.of(JAVA_LONG,
				JAVA_LONG, JAVA_LONG, JAVA_INT, JAVA_LONG, JAVA_LONG));
		defWindowProc = linker.downcallHandle(
			user32.find("DefWindowProcW").orElseThrow(),
			FunctionDescriptor.of(JAVA_LONG,
				JAVA_LONG, JAVA_INT, JAVA_LONG, JAVA_LONG));
		MethodHandle handler = MethodHandles.lookup().findStatic(
			WindowsImeBridge.class, "wndProc", MethodType.methodType(
				long.class, long.class, int.class, long.class, long.class));
		wndProcStub = linker.upcallStub(handler,
			FunctionDescriptor.of(JAVA_LONG,
				JAVA_LONG, JAVA_INT, JAVA_LONG, JAVA_LONG),
			Arena.global());
	} // }}}

	// Returns 0 if the focused window is not of this process.
	private static long focusedWindow() throws Throwable
	{
		long foreground = (long)getForegroundWindow.invokeExact();
		try(Arena arena = Arena.ofConfined())
		{
			MemorySegment processId = arena.allocate(JAVA_INT);
			int thread = (int)getWindowThreadProcessId.invokeExact(
				foreground, processId);
			if(processId.get(JAVA_INT, 0) != ProcessHandle.current().pid())
				return 0;
			MemorySegment info = arena.allocate(THREAD_INFO_SIZE, 8);
			info.set(JAVA_INT, 0, THREAD_INFO_SIZE);
			if((int)getGUIThreadInfo.invokeExact(thread, info) == 0)
				return 0;
			return info.get(JAVA_LONG, THREAD_INFO_FOCUS);
		}
	}

	// {{{ hook() method
	static synchronized void hook(long window) throws Throwable
	{
		if(originalProcs.containsKey(window))
			return;
		long original = (long)getWindowLongPtr.invokeExact(window, GWLP_WNDPROC);
		if(original == 0)
			return;
		// The new procedure can be called before SetWindowLongPtr returns.
		originalProcs.put(window, original);
		long previous = (long)setWindowLongPtr.invokeExact(
			window, GWLP_WNDPROC, wndProcStub.address());
		if(previous == 0)
			originalProcs.remove(window);
	} // }}}

	// Does not restore if the procedure has been replaced again by others.
	private static void unhook(long window, long original) throws Throwable
	{
		long current = (long)getWindowLongPtr.invokeExact(window, GWLP_WNDPROC);
		if(current == wndProcStub.address())
		{
			long ignored = (long)setWindowLongPtr.invokeExact(
				window, GWLP_WNDPROC, original);
		}
	}

	// No window procedure must call into Java while it exits.
	static synchronized void unhookAll()
	{
		disabled = true;
		originalProcs.forEach((window, original) ->
		{
			try
			{
				unhook(window, original);
			}
			catch(Throwable t)
			{
				Log.log(Log.ERROR, WindowsImeBridge.class, t);
			}
		});
	}

	// {{{ answer() method
	/**
	 * Answers a WM_IME_REQUEST message.
	 *
	 * @param snapshot the position of the text, or null
	 * @return false if the message must be passed to the original procedure
	 */
	static boolean answer(ImeSnapshot snapshot, long wParam, long lParam)
	{
		if(snapshot == null || wParam != IMR_QUERYCHARPOSITION || lParam == 0)
			return false;
		return snapshot.writeCharPosition(MemorySegment.ofAddress(lParam)
			.reinterpret(ImeSnapshot.CHAR_POSITION_SIZE));
	} // }}}

	// {{{ wndProc() method
	// Called by Windows. An exception thrown out of this terminates Java.
	private static long wndProc(long window, int message, long wParam, long lParam)
	{
		try
		{
			if(message == WM_IME_REQUEST && answer(
				InputMethodSupport.getCurrentSnapshot(), wParam, lParam))
			{
				return 1;
			}
		}
		catch(Throwable t)
		{
			Log.log(Log.ERROR, WindowsImeBridge.class, t);
		}

		try
		{
			Long original = originalProcs.get(window);
			if(original == null)
			{
				return (long)defWindowProc.invokeExact(
					window, message, wParam, lParam);
			}
			if(message == WM_NCDESTROY)
			{
				unhook(window, original);
				originalProcs.remove(window);
			}
			return (long)callWindowProc.invokeExact(
				original.longValue(), window, message, wParam, lParam);
		}
		catch(Throwable t)
		{
			Log.log(Log.ERROR, WindowsImeBridge.class, t);
			return 0;
		}
	} // }}}
}
