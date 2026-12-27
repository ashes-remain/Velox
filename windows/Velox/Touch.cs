using System.Windows.Controls;

namespace Velox;

/// <summary>
/// Scrolling with a finger (v0.2.5.3). Windows lets lists be dragged, but a plain ScrollViewer has it off: the long log needed
/// the mouse. A tap on a button in it stays a tap.
/// </summary>
public static class Touch
{
    public static ScrollViewer Pan(ScrollViewer s)
    {
        s.PanningMode = PanningMode.VerticalOnly;
        // Pulled past its end, the whole window would shake.
        s.ManipulationBoundaryFeedback += (_, e) => e.Handled = true;
        return s;
    }
}
