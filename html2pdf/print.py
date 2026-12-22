

from jnius import autoclass
from jnius import PythonJavaClass, java_method
from events._events import (
    on_html_convertion_sucess,
    on_html_convertion_error
)

PythonActivity = autoclass(
    "org.kivy.android.PythonActivity"
)
activity = PythonActivity.mActivity
HtmlPdfPrinter = autoclass(
    "org.snehasys.pdf.HtmlPdfPrinter"
)

renderer = HtmlPdfPrinter(activity)

# settings
renderer.OUTPUT_DPI = 300
renderer.PAGE_JPEG_QUALITY = 95
renderer.MAX_IMAGE_DIMENSION = 3000;
renderer.IMAGE_JPEG_QUALITY = 92;


class PdfCallback(PythonJavaClass):

    __javainterfaces__ = [
        "org/snehasys/pdf/HtmlPdfPrinter$Callback"
    ]

    __javacontext__ = "app"

    def __init__(self):
        on_html_convertion_error.bind(self)
        on_html_convertion_sucess.bind(self)

    @java_method("(Ljava/lang/String;)V")
    def onSuccess(self, path):
        print("PDF GENERATED:", path)
        on_html_convertion_sucess(path)

    @java_method("(Ljava/lang/String;)V")
    def onError(self, error):
        print("PDF ERROR:", error)
        on_html_convertion_error(error)



pdf_callback = PdfCallback()


def html2pdf(
    _html:str=None,
    _pdf:str=None,
):
    '''
    Convert specilised ```html``` to ```rasterised pdf```
    - ```@on_html_convertion_error``` err event
    - ```@on_html_convertion_sucess``` sucess event
    '''
    renderer.convert(
        _html,
        _pdf,
        pdf_callback
    )