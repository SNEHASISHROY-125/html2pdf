from kivy.app import App
from kivy.uix.label import Label
from tcp.playerTcpComms import start_tcp_server
from html2pdf.print import (
    html2pdf , 
    on_html_convertion_error , 
    on_html_convertion_sucess,
    renderer
)
import requests

class MyApp(App):

    def build(self):
        return Label(text="html2pdf...")

    def on_start(self):
        start_tcp_server(
            {
                'convert' : lambda *a : html2pdf(
                    "reports" + "/template" + "/html2pdf.html",
                    "reports" + "/output" + "/output.pdf",
                ),
            }
        )

    @on_html_convertion_sucess
    def on_success(self, path):
        # cloud sync
        with open(path, 'rb') as html:
            res = requests.post("http://192.168.1.4:5000/html2pdf", files={"file": html})
            print("file upload : ", res.status_code , res.json())


MyApp().run()