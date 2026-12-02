import argparse
import json
from pathlib import Path

from docx import Document
from docx.oxml import OxmlElement
from docx.shared import Pt, RGBColor


def body(doc, text):
    doc.add_paragraph(text, style="Body Text")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    if args.source.resolve() == args.output.resolve():
        parser.error("Render a candidate before replacing the original")
    guide = Path(__file__).with_name("tiktok-business-publishing.md").read_text(encoding="utf-8")
    spec = json.loads(Path(__file__).with_name("tk-platform-openapi.json").read_text(encoding="utf-8"))
    doc = Document(args.source)
    revision = next((p for p in doc.paragraphs if p.text.startswith(("v1.9 ", "v1.8 ", "v1.7 "))), None)
    if revision is not None and not any(p.text.startswith("v1.10 ") for p in doc.paragraphs):
        revision.insert_paragraph_before(
            "v1.10  2026-12-02：商务 OpenAPI 2.6.0，新增独立 v2 中转及二维码授权。", style=revision.style
        )
    heading = next(p for p in doc.paragraphs if p.text.startswith("16 TikTok "))
    container = heading._p.getparent()
    for element in list(container)[list(container).index(heading._p):]:
        if not element.tag.endswith("}sectPr"):
            container.remove(element)
    doc.add_heading("16 TikTok 商务发布中心", level=1)
    body(doc, "适用 OpenAPI 2.6.0。仅针对 TikTok API for Business Organic 和 TikTok One，不与普通 Content Posting 或 TikTok Shop 混用。")
    table_rows = []
    def flush():
        if not table_rows:
            return
        table = doc.add_table(rows=0, cols=len(table_rows[0]))
        table.style = "Table Grid"
        for i, row in enumerate(table_rows):
            item = table.add_row()
            props = item._tr.get_or_add_trPr()
            props.append(OxmlElement("w:cantSplit"))
            if i == 0:
                props.append(OxmlElement("w:tblHeader"))
            for cell, value in zip(item.cells, row):
                paragraph = cell.paragraphs[0]
                paragraph.paragraph_format.space_after = Pt(2)
                paragraph.paragraph_format.line_spacing = 1.06
                text = paragraph.add_run(value)
                text.bold = i == 0
                text.font.size = Pt(9)
        table_rows.clear()

    sections = iter(("16.1 开通和鉴权", "16.2 调用顺序和发布选项", "16.3 业务子接口"))
    code = False
    for line in guide.splitlines():
        if line.startswith("# ") or line.startswith("<!--") or not line:
            continue
        if line.startswith("| "):
            cells = [s.strip().replace("`", "") for s in line.strip("|").split("|")]
            if cells[0] != "---":
                table_rows.append(cells)
            continue
        flush()
        if line.startswith("## "):
            doc.add_heading(next(sections), level=2)
        elif line.startswith("```"):
            code = not code
        elif code:
            p = doc.add_paragraph(style="Body Text")
            r = p.add_run(line)
            r.font.name = "Consolas"
            r.font.size = Pt(9)
            r.font.color.rgb = RGBColor.from_string("263548")
        else:
            body(doc, line.replace("`", "").replace("**", "").replace(
                "[HMAC 签名规则](tiktok-integration.md#2-hmac-调用规则)", "本文的 HMAC 签名规则"
            ))
    flush()
    doc.add_heading("16.4 接口验收", level=2)
    business = [p for p in spec["paths"] if "/tiktok-business/" in p]
    body(doc, f"共 {len(business)} 个商务 OpenAPI 路径（含 v1 兼容及 v2）。新接入先验证用户扫码同意及连接返回，再分别验证发帖、项目关联和 Watch Now。")
    doc.save(args.output)


if __name__ == "__main__":
    main()
