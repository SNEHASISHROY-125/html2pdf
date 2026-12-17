from jnius import autoclass
from jnius import PythonJavaClass, java_method
import requests

PythonActivity = autoclass(
    "org.kivy.android.PythonActivity"
)

activity = PythonActivity.mActivity

files_dir = activity.getFilesDir().getAbsolutePath()

report_dir = files_dir + "/app/" + "/reports"

html_path = report_dir + "/html2pdf.html"
pdf_path = report_dir + "/output.pdf"

HtmlPdfPrinter = autoclass(
    "org.snehasys.pdf.HtmlPdfPrinter"
)

printer = HtmlPdfPrinter(activity)




class PdfCallback(PythonJavaClass):

    __javainterfaces__ = [
        "org/snehasys/pdf/HtmlPdfPrinter$Callback"
    ]

    __javacontext__ = "app"

    @java_method("(Ljava/lang/String;)V")
    def onSuccess(self, path):
        print("PDF GENERATED:", path)
        # cloud sync
        with open(path, 'rb') as html:
            res = requests.post("http://192.168.1.3:5000/html2pdf", files={"file": html})
            print("file upload : ", res.status_code , res.json())

    @java_method("(Ljava/lang/String;)V")
    def onError(self, error):
        print("PDF ERROR:", error)



pdf_callback = PdfCallback()


def html2pdf(
    _html:str=None,
    _pdf:str=None,
    _callback=None,
):
    printer.convert(
        html_path,
        pdf_path,
        pdf_callback
    )