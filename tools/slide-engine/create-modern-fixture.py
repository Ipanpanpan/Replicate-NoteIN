"""Generate a public synthetic presentation and a matching embedded bitmap."""
from pathlib import Path
import sys

from PIL import Image
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.enum.shapes import MSO_SHAPE
from pptx.util import Pt

out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
photo = out / "fixture-image.png"
Image.new("RGB", (32, 32), (231, 18, 191)).save(photo)
presentation = Presentation()
presentation.slide_width = Pt(720)
presentation.slide_height = Pt(540)
for index, color in enumerate(((20, 75, 225), (20, 195, 45))):
    slide = presentation.slides.add_slide(presentation.slide_layouts[6])
    shape = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, Pt(80), Pt(60), Pt(160), Pt(100))
    shape.fill.solid()
    shape.fill.fore_color.rgb = RGBColor(*color)
    shape.line.fill.background()
    if index == 0:
        slide.shapes.add_picture(str(photo), Pt(360), Pt(270), width=Pt(220), height=Pt(160))
        title = slide.shapes.add_textbox(Pt(100), Pt(220), Pt(240), Pt(55))
        title.text = "Contoh PPTX lokal"
presentation.save(out / "layout.pptx")
