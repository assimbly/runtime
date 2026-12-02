import groovy.xml.XmlParser
import groovy.xml.XmlUtil

// G2: XmlParser (mutable Node tree) -> StringBuilder (new XML document).
// Sandbox-friendly replacement for the MarkupBuilder version: MarkupBuilder DSL calls
// go through invokeMethod, which older sandbox builds deny.
// Heavier than G1: a Node tree, a growing StringBuilder and a final ~650 KB String
// are all alive at the same time.

def xml  = exchange.message.getBody(String)
def root = new XmlParser().parseText(xml)

def out = new StringBuilder(xml.length())
out.append("<directory source='fluxygen-loadtest' count='").append(root.user.size()).append("'>\n")

root.user.each { u ->
    def name = u.lastName.text().toUpperCase() + ', ' + u.firstName.text()
    out.append("  <entry id='").append(u.id.text()).append("'>\n")
    out.append("    <name>").append(XmlUtil.escapeXml(name)).append("</name>\n")
    out.append("    <mail>").append(XmlUtil.escapeXml(u.email.text().toLowerCase())).append("</mail>\n")
    out.append("    <tel>").append(u.phone.text().replaceAll(/\D/, '')).append("</tel>\n")
    out.append("  </entry>\n")
}
out.append("</directory>\n")

exchange.message.setHeader('X-Groovy-OutputLength', out.length())

result = out.toString()
