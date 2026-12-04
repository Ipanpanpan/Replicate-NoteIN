import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.poi.hslf.usermodel.HSLFAutoShape;
import org.apache.poi.hslf.usermodel.HSLFPictureShape;
import org.apache.poi.hslf.usermodel.HSLFSlide;
import org.apache.poi.hslf.usermodel.HSLFSlideShow;
import org.apache.poi.hslf.usermodel.HSLFTextBox;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.sl.usermodel.ShapeType;

// Public, synthetic fixture. Run with the Apache POI scratchpad and its dependencies.
class LayoutFixture {
    public static void main(String[] args) throws Exception {
        Path folder = Path.of(args[0]);
        try (var show = new HSLFSlideShow()) {
            show.setPageSize(new Dimension(720, 540));
            HSLFSlide first = show.createSlide();
            HSLFSlide second = show.createSlide();
            banner(first, new Color(20, 75, 225));
            banner(second, new Color(20, 195, 45));
            var picture = new HSLFPictureShape(show.addPicture(
                Files.readAllBytes(folder.resolve("fixture-image.png")), PictureData.PictureType.PNG));
            picture.setAnchor(new Rectangle2D.Double(360, 270, 220, 160));
            first.addShape(picture);
            var heading = new HSLFTextBox();
            heading.setAnchor(new Rectangle2D.Double(100, 220, 240, 55));
            heading.setText("Contoh PPT lokal");
            first.addShape(heading);
            try (var out = Files.newOutputStream(folder.resolve("layout.ppt"))) {
                show.write(out);
            }
        }
    }

    private static void banner(HSLFSlide slide, Color color) {
        var shape = new HSLFAutoShape(ShapeType.RECT);
        shape.setFillColor(color);
        shape.setLineColor(color);
        shape.setAnchor(new Rectangle2D.Double(80, 60, 160, 100));
        slide.addShape(shape);
    }
}
