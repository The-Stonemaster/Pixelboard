using System.Windows;

namespace Pixelboard;

public partial class CropDialog : Window
{
    public CropDialog()
    {
        InitializeComponent();
        DarkTitleBar.Apply(this);
    }

    public bool Crop { get; private set; }

    private void OnFit(object sender, RoutedEventArgs e) => DialogResult = true;

    private void OnCrop(object sender, RoutedEventArgs e)
    {
        Crop = true;
        DialogResult = true;
    }
}
