from kivy.app import App
from kivy.uix.label import Label
from tcp.playerTcpComms import start_tcp_server
from print import html2pdf
class MyApp(App):

    def build(self):
        return Label(text="html2pdf...")

    def on_start(self):
        start_tcp_server(
            {
                'convert' : html2pdf,
            }
        )

MyApp().run()