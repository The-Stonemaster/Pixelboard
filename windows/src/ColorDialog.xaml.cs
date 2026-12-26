using System.Windows;
using System.Windows.Media;

namespace Pixelboard;

public partial class ColorDialog : Window
{
    public ColorDialog(int color)
    {
        InitializeComponent();
        DarkTitleBar.Apply(this);
        (Hue.Value, Saturation.Value, Value.Value) = ColorTools.ToHsv(color);
        ShowPreview();
    }

    public int Color => ColorTools.FromHsv(Hue.Value, Saturation.Value, Value.Value);

    private void ShowPreview() => Preview.Background = new SolidColorBrush(Color.ToColor());

    private void OnChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (Value != null) ShowPreview(); // the first changes come while the window is still being built
    }

    private void OnOk(object sender, RoutedEventArgs e) => DialogResult = true;
}
