from pathlib import Path
from PIL import Image
from reportlab.pdfgen import canvas
from reportlab import rl_config
from reportlab.lib.utils import ImageReader

out = Path("app/build/outputs/tracklist")
rl_config.useA85 = 0
pdf = canvas.Canvas("docs/tracklist-acceptance.pdf", pagesize=(595, 842), invariant=1)
pdf.setTitle("CardLAB rear tracklist acceptance samples")
point = 72 / 25.4
page = 0

def footer():
    pdf.setFont('Helvetica',7)
    pdf.drawString(10*point,842-286*point,'Print at 100%. Cut 1 mm inside border. Round corners.')
    y = 842-290*point
    pdf.line(10*point,y,60*point,y)
    for x in (10,60):
        pdf.line(x*point,y-2,x*point,y+2)
    pdf.drawString(60*point+5,y-2,'50 mm calibration')

for row in (out/'placements.tsv').read_text().splitlines():
    n, p, x, y, w, h, rotated = row.split('\t')
    if int(p) != page:
        footer()
        pdf.showPage()
        page = int(p)
    x,y,w,h = map(float,(x,y,w,h))
    image = Image.open(out/f'{n}.png')
    if rotated == 'true':
        image = image.transpose(Image.Transpose.ROTATE_270)
    pdf.drawImage(ImageReader(image),x*point,842-(y+h)*point,w*point,h*point,mask='auto')
footer()
pdf.save()
