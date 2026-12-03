"""Narrow ctypes adapter for the pinned 64-bit Windows benchmark build."""
import ctypes as c
import math
import os
from contextlib import contextmanager
from pathlib import Path

from PIL import Image

WORK = Path(__file__).resolve().parent / "work"
HANDLE = c.c_void_p
INT = c.c_int
FLOAT = c.c_float
DOUBLE = c.c_double
CSTR = c.c_char_p
U16 = c.c_uint16
CALLBACK = c.CFUNCTYPE
ANNOTATIONS = 1


class Pause(c.Structure):
    pass


PauseCallback = CALLBACK(INT, c.POINTER(Pause))
Pause._fields_ = [("version", INT), ("need_pause", PauseCallback), ("user", HANDLE)]


class Writer(c.Structure):
    pass


WriteCallback = CALLBACK(INT, c.POINTER(Writer), HANDLE, c.c_ulong)
Writer._fields_ = [("version", INT), ("write_block", WriteCallback)]


class Pdfium:
    def __init__(self):
        if c.sizeof(HANDLE) != 8 or os.name != "nt":
            raise RuntimeError("This adapter expects Windows x64.")
        dll = next((WORK / "engines" / "pdfium-win-x64").rglob("pdfium.dll"))
        with os.add_dll_directory(str(dll.parent)):
            self.library = c.CDLL(str(dll))
        signatures = {
            "FPDF_InitLibrary": (None,),
            "FPDF_DestroyLibrary": (None,),
            "FPDF_GetLastError": (c.c_ulong,),
            "FPDF_LoadDocument": (HANDLE, CSTR, CSTR),
            "FPDF_CloseDocument": (None, HANDLE),
            "FPDF_GetPageCount": (INT, HANDLE),
            "FPDF_LoadPage": (HANDLE, HANDLE, INT),
            "FPDF_ClosePage": (None, HANDLE),
            "FPDF_GetPageWidthF": (FLOAT, HANDLE),
            "FPDF_GetPageHeightF": (FLOAT, HANDLE),
            "FPDFBitmap_Create": (HANDLE, INT, INT, INT),
            "FPDFBitmap_Destroy": (None, HANDLE),
            "FPDFBitmap_FillRect": (INT, HANDLE, INT, INT, INT, INT, c.c_ulong),
            "FPDFBitmap_GetStride": (INT, HANDLE),
            "FPDFBitmap_GetBuffer": (HANDLE, HANDLE),
            "FPDF_RenderPageBitmap": (None, HANDLE, HANDLE, INT, INT, INT, INT, INT, INT),
            "FPDF_RenderPageBitmap_Start": (INT, HANDLE, HANDLE, INT, INT, INT, INT, INT, INT, c.POINTER(Pause)),
            "FPDF_RenderPage_Close": (None, HANDLE),
            "FPDFText_LoadPage": (HANDLE, HANDLE),
            "FPDFText_ClosePage": (None, HANDLE),
            "FPDFText_CountChars": (INT, HANDLE),
            "FPDFText_GetText": (INT, HANDLE, INT, INT, c.POINTER(U16)),
            "FPDFText_FindStart": (HANDLE, HANDLE, c.POINTER(U16), c.c_ulong, INT),
            "FPDFText_FindNext": (INT, HANDLE),
            "FPDFText_FindClose": (None, HANDLE),
            "FPDFText_GetSchResultIndex": (INT, HANDLE),
            "FPDFText_GetSchCount": (INT, HANDLE),
            "FPDFText_CountRects": (INT, HANDLE, INT, INT),
            "FPDFText_GetRect": (INT, HANDLE, INT, *([c.POINTER(DOUBLE)] * 4)),
            "FPDFPageObj_CreateNewRect": (HANDLE, FLOAT, FLOAT, FLOAT, FLOAT),
            "FPDFPageObj_SetFillColor": (INT, HANDLE, c.c_uint, c.c_uint, c.c_uint, c.c_uint),
            "FPDFPageObj_Destroy": (None, HANDLE),
            "FPDFPath_SetDrawMode": (INT, HANDLE, INT, INT),
            "FPDFPage_InsertObject": (None, HANDLE, HANDLE),
            "FPDFPage_CountObjects": (INT, HANDLE),
            "FPDFPage_GetObject": (HANDLE, HANDLE, INT),
            "FPDFPageObj_GetType": (INT, HANDLE),
            "FPDFPageObj_Transform": (None, HANDLE, *([DOUBLE] * 6)),
            "FPDFPage_RemoveObject": (INT, HANDLE, HANDLE),
            "FPDFPage_GenerateContent": (INT, HANDLE),
            "FPDF_SaveAsCopy": (INT, HANDLE, c.POINTER(Writer), c.c_ulong),
        }
        for name, (output, *arguments) in signatures.items():
            method = getattr(self.library, name)
            method.restype = output
            method.argtypes = arguments
            setattr(self, name, method)

    def __enter__(self):
        self.FPDF_InitLibrary()
        return self

    def __exit__(self, *_):
        self.FPDF_DestroyLibrary()

    @contextmanager
    def document(self, path, password=None):
        handle = self.FPDF_LoadDocument(str(Path(path).resolve()).encode(), password.encode() if password else None)
        if not handle:
            raise OSError(f"PDFium open failed ({self.FPDF_GetLastError()}): {Path(path).name}")
        try:
            yield handle
        finally:
            self.FPDF_CloseDocument(handle)

    @contextmanager
    def page(self, document, index):
        if not 0 <= index < self.FPDF_GetPageCount(document):
            raise ValueError("Invalid page index")
        handle = self.FPDF_LoadPage(document, index)
        if not handle:
            raise OSError("Could not load page")
        try:
            yield handle
        finally:
            self.FPDF_ClosePage(handle)

    def dimensions(self, page, maximum):
        width = self.FPDF_GetPageWidthF(page)
        height = self.FPDF_GetPageHeightF(page)
        if not all(math.isfinite(size) and size > 0 for size in (width, height)) or not 1 <= maximum <= 4096:
            raise ValueError("Unsafe PDF page or bitmap dimensions")
        scale = maximum / max(width, height)
        return max(1, round(width * scale)), max(1, round(height * scale))

    @contextmanager
    def bitmap(self, width, height):
        if min(width, height) < 1 or width * height > 16_777_216:
            raise ValueError("Bitmap exceeds the benchmark allocation limit")
        handle = self.FPDFBitmap_Create(width, height, 1)
        if not handle:
            raise MemoryError("Could not allocate bitmap")
        try:
            if not self.FPDFBitmap_FillRect(handle, 0, 0, width, height, 0xFFFFFFFF):
                raise OSError("Could not clear bitmap")
            yield handle
        finally:
            self.FPDFBitmap_Destroy(handle)

    def render(self, page, maximum=1024, tile=None, capture=False):
        width, height = self.dimensions(page, maximum)
        x, y, w, h = tile or (0, 0, width, height)
        if not (0 <= x < x + w <= width and 0 <= y < y + h <= height):
            raise ValueError("Tile lies outside the scaled page")
        with self.bitmap(w, h) as bitmap:
            self.FPDF_RenderPageBitmap(bitmap, page, -x, -y, width, height, 0, ANNOTATIONS)
            if capture:
                stride = self.FPDFBitmap_GetStride(bitmap)
                return Image.frombytes("RGBA", (w, h),
                    c.string_at(self.FPDFBitmap_GetBuffer(bitmap), stride * h), "raw", "BGRA", stride)

    def pause_probe(self, page):
        calls = 0

        @PauseCallback
        def should_pause(_):
            nonlocal calls
            calls += 1
            return 1

        width, height = self.dimensions(page, 1024)
        with self.bitmap(width, height) as bitmap:
            pause = Pause(1, should_pause, None)
            try:
                state = self.FPDF_RenderPageBitmap_Start(bitmap, page, 0, 0, width, height, 0, ANNOTATIONS, c.byref(pause))
                return {"status": state, "callbacks": calls, "discarded": True}
            finally:
                self.FPDF_RenderPage_Close(page)

    def text(self, page, term=None):
        handle = self.FPDFText_LoadPage(page)
        if not handle:
            raise OSError("Could not load text layer")
        try:
            count = self.FPDFText_CountChars(handle)
            if not 0 <= count <= 1_000_000:
                raise ValueError("Unsafe text character count")
            buf = (U16 * (2 * count + 1))()
            length = self.FPDFText_GetText(handle, 0, count, buf) if count else 0
            if not 0 <= length <= len(buf):
                raise ValueError("Invalid PDFium text length")
            text = c.string_at(buf, max(0, length - 1) * 2).decode("utf-16-le", errors="replace")
            matches = 0
            first_rect = None
            if term:
                encoded = (term + "\0").encode("utf-16-le")
                needle = (U16 * (len(encoded) // 2)).from_buffer_copy(encoded)
                search = self.FPDFText_FindStart(handle, needle, 0, 0)
                if not search:
                    raise OSError("Could not start text search")
                try:
                    while self.FPDFText_FindNext(search):
                        matches += 1
                        if matches == 1:
                            first = self.FPDFText_GetSchResultIndex(search)
                            size = self.FPDFText_GetSchCount(search)
                            if self.FPDFText_CountRects(handle, first, size) > 0:
                                values = [DOUBLE() for _ in range(4)]
                                if self.FPDFText_GetRect(handle, 0, *(c.byref(v) for v in values)):
                                    first_rect = [round(v.value, 2) for v in values]
                finally:
                    self.FPDFText_FindClose(search)
            return {"text": text, "matches": matches, "first_match_rect": first_rect}
        finally:
            self.FPDFText_ClosePage(handle)

    def edit_sample(self, source, destination, mode):
        with self.document(source) as document:
            with self.page(document, 0) as page:
                if mode == "add":
                    item = self.FPDFPageObj_CreateNewRect(40.0, 250.0, 90.0, 18.0)
                    if not item:
                        raise MemoryError("Could not allocate page path")
                    if not (self.FPDFPageObj_SetFillColor(item, 20, 120, 40, 255) and
                            self.FPDFPath_SetDrawMode(item, 2, 0)):
                        self.FPDFPageObj_Destroy(item)
                        raise OSError("Could not style path")
                    self.FPDFPage_InsertObject(page, item)
                else:
                    # Change a genuine pre-existing graphics object on a copy.
                    for index in range(self.FPDFPage_CountObjects(page)):
                        item = self.FPDFPage_GetObject(page, index)
                        if item and self.FPDFPageObj_GetType(item) == 2:
                            if mode == "move-existing":
                                self.FPDFPageObj_Transform(item, 1, 0, 0, 1, 12, 0)
                            elif mode == "remove-existing":
                                if not self.FPDFPage_RemoveObject(page, item):
                                    raise OSError("Could not remove existing path")
                                self.FPDFPageObj_Destroy(item)
                            else:
                                raise ValueError("Unknown edit experiment")
                            break
                    else:
                        raise ValueError("Fixture lacks an existing path")
                if not self.FPDFPage_GenerateContent(page):
                    raise OSError("Could not generate the modified page content")
            with destination.open("wb") as target:
                @WriteCallback
                def flush(_, data, size):
                    try:
                        return int(target.write(c.string_at(data, size)) == size)
                    except OSError:
                        return 0

                writer = Writer(1, flush)
                if not self.FPDF_SaveAsCopy(document, c.byref(writer), 2):  # FPDF_NO_INCREMENTAL
                    raise OSError("Could not save experimental copy")
