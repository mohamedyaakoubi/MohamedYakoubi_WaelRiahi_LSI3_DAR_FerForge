"""Writes docs/diagrams/architecture.drawio: the programs of Fer forgé, where they run, and what
carries each link. Plain draw.io XML, so it opens and can be edited in draw.io (diagrams.net).

Usage: python docs/diagrams/make_architecture.py docs/diagrams/architecture.drawio
"""
import sys
import xml.etree.ElementTree as ET

INK, GREY = "#1f2933", "#52606d"
FONT = "fontFamily=Helvetica;fontColor=%s;" % INK
GROUP = ("rounded=1;arcSize=3;whiteSpace=wrap;html=1;dashed=1;fillColor=#f7f8fa;strokeColor=#9aa5b1;"
         "verticalAlign=top;align=left;spacingLeft=12;spacingTop=8;fontSize=13;fontStyle=1;") + FONT


def box(fill, stroke):
    return ("rounded=1;arcSize=8;whiteSpace=wrap;html=1;fillColor=%s;strokeColor=%s;strokeWidth=1.5;"
            "fontSize=12;verticalAlign=middle;" % (fill, stroke)) + FONT


APP = box("#ffffff", GREY)
SERVER = box("#e8f0fb", "#1c5aa6")
CORBA = box("#eef6ea", "#3f7d2a")
OUTSIDE = box("#fdf4e3", "#a8650f")
WEB = box("#f4ecf7", "#7b3f99")
NOTE = "text;html=1;whiteSpace=wrap;align=left;verticalAlign=top;fontSize=12;" + FONT


def edge(color):
    return ("edgeStyle=orthogonalEdgeStyle;rounded=1;html=1;endArrow=block;endFill=1;strokeWidth=1.6;"
            "strokeColor=%s;fontSize=11;fontColor=%s;labelBackgroundColor=#ffffff;fontFamily=Helvetica;" % (color, color))


RMI, UDP, JMS, TCP, TLS, HTTP = edge("#1c5aa6"), edge("#b42318"), edge("#a8650f"), edge("#3f7d2a"), edge("#52606d"), edge("#7b3f99")


class Page:
    def __init__(self):
        self.diagram = ET.Element("diagram", name="Architecture", id="arch")
        model = ET.SubElement(self.diagram, "mxGraphModel", dx="1200", dy="800", grid="1", gridSize="10", guides="1",
                              tooltips="1", connect="1", arrows="1", fold="1", page="1", pageScale="1",
                              pageWidth="1500", pageHeight="760", math="0", shadow="0")
        self.root = ET.SubElement(model, "root")
        ET.SubElement(self.root, "mxCell", id="0")
        ET.SubElement(self.root, "mxCell", id="1", parent="0")
        self.n = 0

    def box(self, label, x, y, w, h, style, cid=None):
        self.n += 1
        cid = cid or "c%d" % self.n
        c = ET.SubElement(self.root, "mxCell", id=cid, value=label, style=style, vertex="1", parent="1")
        ET.SubElement(c, "mxGeometry", x=str(x), y=str(y), width=str(w), height=str(h), **{"as": "geometry"})
        return cid

    def link(self, src, dst, label, style, exit=None, entry=None, points=(), loff=(0, 0)):
        self.n += 1
        st = style
        if exit:
            st += "exitX=%s;exitY=%s;exitDx=0;exitDy=0;" % exit
        if entry:
            st += "entryX=%s;entryY=%s;entryDx=0;entryDy=0;" % entry
        c = ET.SubElement(self.root, "mxCell", id="e%d" % self.n, value=label, style=st, edge="1", parent="1",
                          source=src, target=dst)
        g = ET.SubElement(c, "mxGeometry", relative="1", **{"as": "geometry"})
        if points:
            arr = ET.SubElement(g, "Array", **{"as": "points"})
            for px, py in points:
                ET.SubElement(arr, "mxPoint", x=str(px), y=str(py))
        if loff != (0, 0):
            ET.SubElement(g, "mxPoint", x=str(loff[0]), y=str(loff[1]), **{"as": "offset"})


def architecture():
    p = Page()
    p.box("Event crew's laptops<br><span style='font-weight:normal'>private network (Tailscale)</span>", 20, 20, 280, 560, GROUP)
    judge = p.box("<b>Judge app</b><br>JavaFX", 50, 130, 220, 70, APP)
    console = p.box("<b>Organizer console</b><br>JavaFX", 50, 300, 220, 70, APP)
    projector = p.box("<b>Projector</b><br>JavaFX, the room's screen", 50, 470, 220, 70, APP)

    p.box("Cloud machine<br><span style='font-weight:normal'>Google Cloud, Milan · one Docker container per program</span>",
          400, 20, 600, 560, GROUP)
    server = p.box("<b>Score server</b> (Java 25)<br><br>RMI registry and services, found by JNDI name<br>"
                   "ActiveMQ broker (JMS)<br>UDP presence<br>signed, hash-chained record", 430, 130, 300, 230, SERVER)
    gateway = p.box("<b>Web gateway</b><br>Java 25, HTTP and WebSocket", 790, 150, 180, 80, WEB)
    tunnel = p.box("<b>Tunnel connector</b><br>Cloudflare, outbound only", 790, 290, 180, 70, WEB)
    bridge = p.box("<b>CORBA bridge</b><br>Java 8, idlj stubs", 500, 470, 170, 80, CORBA)
    fairness = p.box("<b>Fairness service</b><br>Python, omniORBpy", 790, 470, 180, 80, CORBA)

    p.box("Outside services", 1100, 20, 380, 560, GROUP)
    hedera = p.box("<b>Hedera testnet</b><br>public ledger: record fingerprints", 1130, 110, 320, 60, OUTSIDE)
    neon = p.box("<b>Neon PostgreSQL</b><br>off-site copy of the record", 1130, 190, 320, 60, OUTSIDE)
    gemini = p.box("<b>Gemini on Vertex AI</b><br>advice only, cost capped", 1130, 270, 320, 60, OUTSIDE)
    browsers = p.box("<b>Browsers</b><br>reviewers and viewers, nothing installed", 1130, 380, 320, 70, WEB)
    vercel = p.box("<b>Public page</b><br>static files on Vercel", 1130, 500, 320, 60, WEB)

    p.link(judge, server, "RMI + JNDI: signed score,<br>signed receipt back", RMI, exit=(1, 0.3), entry=(0, 0.0913), loff=(0, -14))
    p.link(judge, server, "UDP heartbeat every 2 s", UDP, exit=(1, 0.75), entry=(0, 0.228), loff=(0, 12))
    p.link(console, server, "RMI: signed commands", RMI, exit=(1, 0.25), entry=(0, 0.815), loff=(0, -12))
    p.link(server, console, "JMS: presence", JMS, exit=(0, 0.98), entry=(1, 0.794), loff=(0, 12))
    p.link(server, projector, "JMS: live ranking", JMS, exit=(0.0833, 1), entry=(1, 0.5), points=[(455, 505)], loff=(0, 12))
    p.link(server, gateway, "JMS", JMS, exit=(1, 0.261), entry=(0, 0.5))
    p.link(gateway, tunnel, "", HTTP, exit=(0.5, 1), entry=(0.5, 0))
    p.link(tunnel, browsers, "HTTPS,<br>WebSocket", HTTP, exit=(1, 0.5), entry=(0, 0.5), points=[(1050, 325), (1050, 415)])
    p.link(vercel, browsers, "the page", HTTP, exit=(0.5, 0), entry=(0.5, 1))
    p.link(server, bridge, "TCP: one JSON line", TCP, exit=(0.5, 1), entry=(0.47, 0))
    p.link(bridge, fairness, "CORBA (IIOP)", TCP, exit=(1, 0.5), entry=(0, 0.5))
    p.link(server, hedera, "TLS", TLS, exit=(0.6, 0), entry=(0, 0.5), points=[(610, 95), (1090, 95), (1090, 140)])
    p.link(server, neon, "", TLS, exit=(0.75, 0), entry=(0, 0.5), points=[(655, 105), (1080, 105), (1080, 220)])
    p.link(server, gemini, "", TLS, exit=(0.9, 0), entry=(0, 0.5), points=[(700, 115), (1070, 115), (1070, 300)])

    p.box("RMI, JMS and UDP ports are open on the private network only. The web gateway is the one program "
          "browsers reach, through an outbound tunnel, so no port of the cloud machine faces the internet.",
          20, 600, 1460, 40, NOTE)
    return p


def main(out):
    mxfile = ET.Element("mxfile", host="app.diagrams.net", agent="make_architecture.py", version="24.0.0")
    mxfile.append(architecture().diagram)
    ET.ElementTree(mxfile).write(out, encoding="utf-8", xml_declaration=True)
    print("wrote", out)


if __name__ == "__main__":
    main(sys.argv[1])
