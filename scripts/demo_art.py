"""Original artwork used by the Genesis browser acceptance run."""
from pathlib import Path
from random import Random

from PIL import Image, ImageDraw, ImageFont


def types(size, variant="arialbd"):
    return ImageFont.truetype(str(Path("C:/Windows/Fonts") / f"{variant}.ttf"), size)


def texture(image, seed):
    rng = Random(seed)
    pixels = image.load()
    for y in range(image.height):
        for x in range(image.width):
            noise = rng.randrange(-9, 10)
            r, g, b = pixels[x, y]
            pixels[x, y] = tuple(max(0, min(255, channel + noise)) for channel in (r, g, b))
    return image


def night_store():
    image = Image.new("RGB", (820, 620), "#23354f")
    draw = ImageDraw.Draw(image)
    for y in range(620):
        draw.line((0, y, 820, y), (25 + y // 23, 35 + y // 19, 65 + y // 15))
    rng = Random(4)
    for _ in range(170):
        x, y = rng.randrange(820), rng.randrange(400)
        radius = rng.choice((1, 1, 1, 2, 2, 3))
        draw.ellipse((x, y, x + radius, y + radius), rng.choice(("#b5b4ac", "#f7dfac", "#829a9f")))
    draw.ellipse((551, 56, 727, 232), "#eaca8b")
    draw.ellipse((584, 47, 733, 198), "#1e294e")
    draw.polygon([(0, 434), (185, 410), (345, 444), (566, 414), (820, 422), (820, 620), (0, 620)], "#877b91")
    draw.polygon([(0, 457), (239, 435), (403, 470), (820, 448), (820, 620), (0, 620)], "#645b78")
    draw.polygon([(164, 505), (388, 456), (667, 479), (798, 556), (533, 585)], "#9d7b82")
    draw.polygon([(140, 517), (348, 476), (688, 489), (753, 535), (572, 552)], "#bb968d")
    draw.rectangle((142, 288, 677, 464), "#282b44")
    draw.polygon([(677, 288), (724, 319), (724, 459), (677, 464)], "#181b32")
    draw.rectangle((156, 285, 665, 325), "#edf2b7")
    draw.rectangle((156, 328, 665, 339), "#f5a48f")
    draw.text((408, 303), "LUNAR MART", "#354849", font=types(26), anchor="mm")
    draw.rectangle((173, 352, 414, 442), "#e6bb83")
    draw.rectangle((440, 352, 517, 463), "#f2d498")
    draw.rectangle((540, 352, 646, 442), "#f0a97a")
    for x in (235, 295, 355, 478, 593):
        draw.line((x, 353, x, 445 if x != 478 else 463), "#906269", width=5)
    for x in (189, 251, 311, 373, 550, 603):
        draw.rectangle((x, 395, x + 29, 431), "#826066")
        draw.rectangle((x + 5, 388, x + 24, 407), "#f3dd9d")
    draw.line((173, 425, 412, 425), "#aa7769", width=4)
    draw.line((542, 420, 646, 420), "#aa7769", width=4)
    draw.ellipse((479, 417, 486, 423), "#634343")
    draw.ellipse((277, 523, 392, 547), "#665574")
    draw.ellipse((304, 470, 360, 533), "#29263a")
    draw.ellipse((313, 450, 364, 493), "#29263a")
    draw.polygon([(320, 470), (317, 440), (339, 460), (358, 440), (365, 475)], "#29263a")
    draw.arc((269, 476, 335, 528), 83, 247, "#29263a", width=12)
    draw.ellipse((346, 471, 352, 475), "#eaba8b")
    return texture(image, 20)


def loading():
    image = Image.new("RGB", (650, 730), "#e6d4a7")
    draw = ImageDraw.Draw(image)
    for y in range(730):
        draw.line((0, y, 650, y), (209 + y // 31, 191 + y // 36, 140 + y // 42))
    for y in range(25, 729, 29):
        draw.line((0, y, 650, y), "#ceb984")
    draw.ellipse((29, 101, 621, 700), "#e9ca85")
    draw.ellipse((62, 619, 588, 704), "#bd9a60")
    draw.line((316, 309, 255, 138), "#4f5d4d", width=9)
    draw.line((331, 308, 420, 139), "#4f5d4d", width=9)
    for x, y in ((255, 138), (420, 139)):
        draw.ellipse((x-10, y-10, x+10, y+10), "#4f5d4d")
    draw.rounded_rectangle((100, 256, 562, 607), 38, "#4cd592")
    draw.rounded_rectangle((69, 248, 532, 587), 37, "#3a584e", outline="#283f38", width=8)
    draw.rounded_rectangle((93, 274, 433, 549), 36, "#718d6d")
    draw.rounded_rectangle((106, 288, 419, 536), 34, "#1d4038")
    for y in range(298, 528, 6):
        draw.line((122, y, 403, y), "#244d42")
    draw.ellipse((163, 330, 354, 472), "#a1bb87")
    draw.ellipse((179, 352, 324, 489), "#1d4038")
    draw.polygon([(177, 412), (181, 340), (224, 374), (279, 373), (325, 336), (328, 418)], "#1d4038")
    draw.ellipse((212, 409, 230, 420), "#dddf94")
    draw.ellipse((278, 409, 296, 420), "#dddf94")
    draw.rounded_rectangle((147, 484, 380, 503), 7, "#88a47e")
    draw.rounded_rectangle((151, 488, 284, 499), 5, "#e6daa4")
    for y in (333, 415):
        draw.ellipse((457, y, 508, y+51), "#bdcf9b")
        draw.ellipse((463, y+6, 502, y+45), "#536c5a")
        draw.line((482, y+14, 492, y+34), "#cfdbb0", width=5)
    for y in range(499, 540, 9):
        draw.line((456, y, 508, y), "#b5c389", width=2)
    draw.text((325, 659), "BUFFERING …", "#315246", font=types(24), anchor="mm")
    return texture(image, 9)


def algorithm():
    image = Image.new("RGB", (670, 670), "#c65b49")
    draw = ImageDraw.Draw(image)
    draw.ellipse((101, 86, 578, 565), "#eb996d")
    draw.ellipse((125, 111, 557, 544), "#d97657", outline="#ebad83", width=4)
    for x in range(40, 650, 24):
        draw.line((x, 22, x + 22, 22), "#f2b17f")
        draw.line((x, 649, x + 22, 649), "#f2b17f")
    draw.polygon([(158, 493), (217, 382), (368, 418), (465, 507), (377, 532)], "#6a4050")
    draw.ellipse((195, 251, 476, 508), "#d6ceb5")
    draw.ellipse((300, 159, 477, 359), "#59434f")
    draw.ellipse((340, 188, 480, 332), "#d4b9a3")
    draw.polygon([(475, 238), (547, 260), (475, 279)], "#eece7e")
    draw.ellipse((430, 211, 455, 234), "#383248")
    draw.ellipse((438, 214, 446, 221), "#f6dfac")
    draw.ellipse((223, 300, 418, 465), "#a88180")
    draw.polygon([(224, 325), (293, 397), (404, 428), (328, 462), (233, 419)], "#815b71")
    draw.polygon([(359, 342), (450, 355), (406, 404), (358, 387)], "#53756a")
    draw.polygon([(334, 352), (354, 390), (301, 404), (285, 374)], "#53756a")
    draw.ellipse((342, 359, 370, 385), "#a8a57b")
    draw.line((281, 474, 272, 536), "#eece7e", width=6)
    draw.line((369, 474, 375, 532), "#eece7e", width=6)
    draw.line((247, 539, 294, 535), "#eece7e", width=6)
    draw.line((371, 533, 408, 527), "#eece7e", width=6)
    draw.rectangle((41, 568, 627, 633), "#a54d45")
    draw.text((334, 600), "PLEASE DO NOT FEED THE ALGORITHM", "#f8d1ac", font=types(21), anchor="mm")
    for x, y in ((91, 142), (580, 119), (579, 378), (130, 436)):
        draw.line((x-12, y, x+12, y), "#f4c68f", width=3)
        draw.line((x, y-12, x, y+12), "#f4c68f", width=3)
    return texture(image, 33)


def build(out: Path) -> list[Path]:
    out.mkdir(parents=True, exist_ok=True)
    files = []
    for name, work in (("lunar-mart", night_store), ("buffering", loading), ("algorithm", algorithm)):
        path = out / (name + ".png")
        work().save(path)
        files.append(path)
    return files
