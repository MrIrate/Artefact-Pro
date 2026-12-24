//! Markdown files (.md) as notes: the text read by pulldown-cmark (CommonMark with GitHub's
//! tables, task lists and strikethrough) into a flat list of blocks the app draws as one flowing
//! page, and edits that change only the bytes of the block they touch.
//!
//! Nothing is kept between calls: every function takes the file's text and gives back the text
//! (changed or not) with its blocks read again, so the app holds one string and the engine never
//! disagrees with it. A block's `edit` is its own Markdown (a paragraph's words with their `**`, an
//! item's text after its marker and box, a code block's code), and writing it back splices those
//! bytes in place: everything else in the file stays byte for byte as it was.

use pulldown_cmark::{Alignment, CodeBlockKind, Event, Options, Parser, Tag, TagEnd};

use crate::MobileError;

/// What a block is.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum MdKind {
    /// `#` to `######` (or an underlined title); `level` says which.
    Heading,
    Paragraph,
    /// A list item (`-`, `*`, `+` or `1.`), a task when `checked` is set.
    Item,
    /// A `>` quote, drawn and edited as a whole.
    Quote,
    /// Fenced or indented code; `lang` is the fence's language.
    Code,
    /// A GitHub table: `cells`, `columns`, `aligns`.
    Table,
    /// A paragraph holding one picture only: `src`, `alt`.
    Image,
    /// A thematic break (`---`).
    Rule,
    /// HTML or front matter, shown as it is written.
    Raw,
}

/// A table column's alignment.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum MdAlign {
    None,
    Left,
    Center,
    Right,
}

/// A run of text drawn one way.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct MdSpan {
    pub text: String,
    pub bold: bool,
    pub italic: bool,
    pub code: bool,
    pub strike: bool,
    /// Where a link goes (a picture inside text links to its file).
    pub link: Option<String>,
}

/// One table cell.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MdCell {
    pub row: u32,
    pub col: u32,
    pub header: bool,
    pub spans: Vec<MdSpan>,
}

/// One block of the page, in reading order.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MdBlock {
    pub kind: MdKind,
    /// A heading's level, 1 to 6 (0 for other blocks).
    pub level: u32,
    /// How many lists it sits in: 0 at the left margin, an item of a top-level list too.
    pub depth: u32,
    /// What it shows: the words with their styles (a code block: its code as one span).
    pub spans: Vec<MdSpan>,
    /// A task item's box: ticked or not; None for anything else.
    pub checked: Option<bool>,
    /// An ordered item's number.
    pub number: Option<u64>,
    /// A code block's language, from its fence.
    pub lang: String,
    /// A picture's path or address and its words.
    pub src: String,
    pub alt: String,
    /// A table's columns, their alignment and its cells.
    pub columns: u32,
    pub aligns: Vec<MdAlign>,
    pub cells: Vec<MdCell>,
    /// The block's own Markdown, as the editor shows it (lines joined with `\n`, the list's
    /// indent taken off continuation lines).
    pub edit: String,
    /// Where it sits in the file (UTF-8 bytes): the whole block, markers included.
    pub start: u32,
    pub end: u32,
}

/// A Markdown file read: its text and its blocks. `focus` is the block an edit made (a new item).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct MdDocument {
    pub source: String,
    pub blocks: Vec<MdBlock>,
    pub focus: Option<u32>,
}

/// A block as it is read, with where its parts are in the file.
#[derive(Debug, Clone)]
struct Block {
    out: MdBlock,
    /// The whole block's bytes.
    range: (usize, usize),
    /// Its editable bytes; `fixed`: set once (paragraphs, raw blocks), else grown by each inline event.
    edit: Option<(usize, usize)>,
    fixed: bool,
    /// The `[` of a task's box.
    task: Option<usize>,
    /// An item's marker, as it is written.
    mark: Option<Mark>,
    /// An item whose own text has ended (a nested block began).
    closed: bool,
    /// A fenced code block (its code is between the fences).
    fenced: bool,
}

/// How a list item is written: what comes before its marker, the marker, and the column its text starts at.
#[derive(Debug, Clone)]
struct Mark {
    lead: String,
    bullet: String,
    /// Where its text starts when nothing follows the marker (an empty item).
    content: usize,
    /// The column its continuation lines are indented to.
    column: usize,
    loose: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Sink {
    None,
    Block(usize),
    Cell,
}

#[derive(Debug, Default)]
struct Style {
    bold: u32,
    italic: u32,
    strike: u32,
    code: bool,
    links: Vec<String>,
    /// Inside a picture: its words are its alt text.
    image: u32,
}

#[derive(Debug)]
struct TableState {
    block: usize,
    row: u32,
    col: u32,
    head: bool,
    cell: Vec<MdSpan>,
}

/// A paragraph being read: whether it is one picture and nothing else.
#[derive(Debug)]
struct Para {
    block: usize,
    images: Vec<(String, String)>,
    other: bool,
}

struct Reader<'s> {
    src: &'s str,
    blocks: Vec<Block>,
    lists: Vec<Option<u64>>,
    items: Vec<usize>,
    sink: Sink,
    style: Style,
    quote: u32,
    table: Option<TableState>,
    para: Option<Para>,
}

fn options() -> Options {
    Options::ENABLE_TABLES
        | Options::ENABLE_TASKLISTS
        | Options::ENABLE_STRIKETHROUGH
        | Options::ENABLE_YAML_STYLE_METADATA_BLOCKS
        | Options::ENABLE_PLUSES_DELIMITED_METADATA_BLOCKS
}

/// The UTF-8 byte order mark's length, if the text starts with one.
fn bom(src: &str) -> usize {
    if src.starts_with('\u{feff}') { '\u{feff}'.len_utf8() } else { 0 }
}

fn u32_of(n: usize) -> u32 {
    u32::try_from(n).unwrap_or(u32::MAX)
}

/// Where the line holding byte `at` starts.
fn line_start(src: &str, at: usize) -> usize {
    src.get(..at).and_then(|s| s.rfind('\n')).map_or(0, |i| i + 1)
}

/// Where the line holding byte `at` ends (its `\r\n` or `\n`, or the end of the text).
fn line_end(src: &str, at: usize) -> usize {
    let end = src.get(at..).and_then(|s| s.find('\n')).map_or(src.len(), |i| at + i);
    if end > at && src.as_bytes().get(end - 1) == Some(&b'\r') && end < src.len() { end - 1 } else { end }
}

/// How wide `s` is in columns (a tab reaches the next multiple of 4).
fn width(s: &str) -> usize {
    s.chars().fold(0, |w, c| if c == '\t' { w + 4 - w % 4 } else { w + 1 })
}

/// `range` with the whitespace at its end left off.
fn trimmed(src: &str, (a, b): (usize, usize)) -> (usize, usize) {
    let b = b.min(src.len());
    let t = src.get(a..b).map_or(0, |s| s.trim_end().len());
    (a, a + t)
}

/// The line ending the file uses.
fn eol(src: &str) -> &'static str {
    if src.contains("\r\n") { "\r\n" } else { "\n" }
}

impl<'s> Reader<'s> {
    fn new(src: &'s str) -> Self {
        Reader {
            src,
            blocks: Vec::new(),
            lists: Vec::new(),
            items: Vec::new(),
            sink: Sink::None,
            style: Style::default(),
            quote: 0,
            table: None,
            para: None,
        }
    }

    fn push(&mut self, kind: MdKind, range: (usize, usize)) -> usize {
        let depth = u32_of(self.items.len());
        self.blocks.push(Block {
            out: MdBlock {
                kind,
                level: 0,
                depth,
                spans: Vec::new(),
                checked: None,
                number: None,
                lang: String::new(),
                src: String::new(),
                alt: String::new(),
                columns: 0,
                aligns: Vec::new(),
                cells: Vec::new(),
                edit: String::new(),
                start: u32_of(range.0),
                end: u32_of(range.1),
            },
            range,
            edit: None,
            fixed: false,
            task: None,
            mark: None,
            closed: false,
            fenced: false,
        });
        self.blocks.len() - 1
    }

    /// A block of its own begins: the item it is in has said all its own words.
    fn close_item(&mut self) {
        if let Some(&i) = self.items.last()
            && let Some(b) = self.blocks.get_mut(i)
        {
            b.closed = true;
        }
        self.sink = Sink::None;
    }

    /// A new part inside a quote starts on a new line of it.
    fn quote_break(&mut self) {
        if let Sink::Block(q) = self.sink
            && let Some(b) = self.blocks.get_mut(q)
            && !b.out.spans.is_empty()
        {
            add_span(&mut b.out.spans, "\n", &Style::default());
        }
    }

    /// Where inline text goes: the block being read, an item still on its words, or a new paragraph.
    fn sink_for(&mut self, range: (usize, usize)) -> Sink {
        if self.sink != Sink::None {
            return self.sink;
        }
        if let Some(&i) = self.items.last()
            && self.blocks.get(i).is_some_and(|b| !b.closed)
        {
            self.sink = Sink::Block(i);
            return self.sink;
        }
        let p = self.push(MdKind::Paragraph, range);
        self.sink = Sink::Block(p);
        self.sink
    }

    /// Inline markup at `range`: the block's editable part grows to hold it.
    fn grow(&mut self, range: (usize, usize)) {
        if let Sink::Block(i) = self.sink
            && let Some(b) = self.blocks.get_mut(i)
            && !b.fixed
        {
            b.edit = Some(b.edit.map_or(range, |(a, z)| (a.min(range.0), z.max(range.1))));
            b.range = (b.range.0.min(range.0), b.range.1.max(range.1));
        }
    }

    fn text(&mut self, text: &str, range: (usize, usize)) {
        let sink = self.sink_for(range);
        self.grow(range);
        if let Some(p) = &mut self.para {
            if self.style.image > 0 {
                if let Some(last) = p.images.last_mut() {
                    last.1.push_str(text);
                }
            } else if !text.trim().is_empty() {
                p.other = true;
            }
        }
        let image = self.style.image > 0;
        let style = &self.style;
        let spans = match sink {
            Sink::Block(i) => self.blocks.get_mut(i).map(|b| &mut b.out.spans),
            Sink::Cell => self.table.as_mut().map(|t| &mut t.cell),
            Sink::None => None,
        };
        if let Some(spans) = spans {
            if image {
                let mut s = Style { italic: style.italic + 1, ..Style::default() };
                s.links.clone_from(&style.links);
                add_span(spans, text, &s);
            } else {
                add_span(spans, text, style);
            }
        }
    }

    fn event(&mut self, ev: Event<'_>, range: (usize, usize)) {
        match ev {
            Event::Start(tag) => self.start(tag, range),
            Event::End(tag) => self.end(tag, range),
            Event::Text(t) => self.text(&t, range),
            Event::Code(t) => {
                let code = std::mem::replace(&mut self.style.code, true);
                if let Some(p) = &mut self.para {
                    p.other = true;
                }
                self.text(&t, range);
                self.style.code = code;
            }
            Event::Html(t) | Event::InlineHtml(t) | Event::InlineMath(t) | Event::DisplayMath(t) => self.text(&t, range),
            Event::FootnoteReference(t) => self.text(&format!("[^{t}]"), range),
            Event::SoftBreak => self.text(" ", range),
            Event::HardBreak => self.text("\n", range),
            Event::Rule => {
                if self.quote > 0 {
                    self.quote_break();
                    self.text("———", range);
                } else {
                    self.close_item();
                    let r = trimmed(self.src, range);
                    let i = self.push(MdKind::Rule, r);
                    if let Some(b) = self.blocks.get_mut(i) {
                        b.edit = Some(r);
                        b.fixed = true;
                    }
                }
            }
            Event::TaskListMarker(done) => {
                if self.quote > 0 {
                    self.text(if done { "☑ " } else { "☐ " }, range);
                } else if let Some(&i) = self.items.last()
                    && let Some(b) = self.blocks.get_mut(i)
                {
                    b.out.checked = Some(done);
                    b.task = Some(range.0);
                }
            }
        }
    }

    fn start(&mut self, tag: Tag<'_>, range: (usize, usize)) {
        match tag {
            Tag::Paragraph => {
                if self.quote > 0 {
                    self.quote_break();
                    return;
                }
                if self.table.is_some() {
                    return;
                }
                if let Some(&i) = self.items.last()
                    && let Some(b) = self.blocks.get_mut(i)
                    && !b.closed
                    && b.out.spans.is_empty()
                {
                    // a loose list's item: its first paragraph is its own words
                    if let Some(m) = &mut b.mark {
                        m.loose = true;
                    }
                    self.sink = Sink::Block(i);
                    return;
                }
                self.close_item();
                let r = trimmed(self.src, range);
                let i = self.push(MdKind::Paragraph, r);
                if let Some(b) = self.blocks.get_mut(i) {
                    b.edit = Some(r);
                    b.fixed = true;
                }
                self.sink = Sink::Block(i);
                self.para = Some(Para { block: i, images: Vec::new(), other: false });
            }
            Tag::Heading { level, .. } => {
                if self.quote > 0 {
                    self.quote_break();
                    return;
                }
                self.close_item();
                let i = self.push(MdKind::Heading, trimmed(self.src, range));
                if let Some(b) = self.blocks.get_mut(i) {
                    b.out.level = level as u32;
                }
                self.sink = Sink::Block(i);
            }
            Tag::BlockQuote(_) => {
                if self.quote == 0 {
                    self.close_item();
                    let r = trimmed(self.src, range);
                    let i = self.push(MdKind::Quote, r);
                    if let Some(b) = self.blocks.get_mut(i) {
                        b.edit = Some(r);
                        b.fixed = true;
                    }
                    self.sink = Sink::Block(i);
                } else {
                    self.quote_break();
                }
                self.quote += 1;
            }
            Tag::CodeBlock(kind) => {
                if self.quote > 0 {
                    self.quote_break();
                    self.style.code = true;
                    return;
                }
                self.close_item();
                let r = trimmed(self.src, range);
                let i = self.push(MdKind::Code, r);
                if let Some(b) = self.blocks.get_mut(i) {
                    match kind {
                        CodeBlockKind::Fenced(info) => {
                            b.out.lang = info.split_whitespace().next().unwrap_or_default().to_string();
                            b.fenced = true;
                        }
                        CodeBlockKind::Indented => {
                            b.edit = Some(r);
                            b.fixed = true;
                        }
                    }
                }
                self.style.code = true;
                self.sink = Sink::Block(i);
            }
            Tag::HtmlBlock | Tag::MetadataBlock(_) => {
                if self.quote > 0 {
                    self.quote_break();
                    return;
                }
                self.close_item();
                let r = trimmed(self.src, range);
                let i = self.push(MdKind::Raw, r);
                if let Some(b) = self.blocks.get_mut(i) {
                    b.edit = Some(r);
                    b.fixed = true;
                }
                self.sink = Sink::Block(i);
            }
            Tag::List(first) => {
                if self.quote == 0 {
                    self.close_item();
                }
                self.lists.push(first);
            }
            Tag::Item => {
                let number = self.lists.last_mut().and_then(|n| {
                    let now = *n;
                    if let Some(k) = n {
                        *k = k.saturating_add(1);
                    }
                    now
                });
                if self.quote > 0 {
                    self.quote_break();
                    let bullet = number.map_or_else(|| "• ".to_string(), |n| format!("{n}. "));
                    self.text(&bullet, range);
                    return;
                }
                self.close_item();
                let i = self.push(MdKind::Item, range);
                let mark = mark(self.src, range.0);
                if let Some(b) = self.blocks.get_mut(i) {
                    b.out.number = number;
                    b.mark = Some(mark);
                }
                self.items.push(i);
                self.sink = Sink::Block(i);
            }
            Tag::Table(aligns) => {
                if self.quote > 0 {
                    self.quote_break();
                    return;
                }
                self.close_item();
                let r = trimmed(self.src, range);
                let i = self.push(MdKind::Table, r);
                if let Some(b) = self.blocks.get_mut(i) {
                    b.edit = Some(r);
                    b.fixed = true;
                    b.out.columns = u32_of(aligns.len());
                    b.out.aligns = aligns
                        .iter()
                        .map(|a| match a {
                            Alignment::None => MdAlign::None,
                            Alignment::Left => MdAlign::Left,
                            Alignment::Center => MdAlign::Center,
                            Alignment::Right => MdAlign::Right,
                        })
                        .collect();
                }
                self.table = Some(TableState { block: i, row: 0, col: 0, head: false, cell: Vec::new() });
                self.sink = Sink::None;
            }
            Tag::TableHead => {
                if let Some(t) = &mut self.table {
                    t.head = true;
                    t.col = 0;
                }
            }
            Tag::TableRow => {
                if let Some(t) = &mut self.table {
                    t.col = 0;
                }
            }
            Tag::TableCell => {
                if self.quote > 0 {
                    self.text(" | ", range);
                    return;
                }
                if let Some(t) = &mut self.table {
                    t.cell.clear();
                    self.sink = Sink::Cell;
                }
            }
            Tag::Emphasis => {
                self.grow(range);
                self.style.italic += 1;
            }
            Tag::Strong => {
                self.grow(range);
                self.style.bold += 1;
            }
            Tag::Strikethrough => {
                self.grow(range);
                self.style.strike += 1;
            }
            Tag::Link { dest_url, .. } => {
                self.sink_for(range);
                self.grow(range);
                self.style.links.push(dest_url.to_string());
            }
            Tag::Image { dest_url, .. } => {
                self.sink_for(range);
                self.grow(range);
                if let Some(p) = &mut self.para {
                    p.images.push((dest_url.to_string(), String::new()));
                }
                self.style.links.push(dest_url.to_string());
                self.style.image += 1;
            }
            Tag::Superscript | Tag::Subscript => self.grow(range),
            Tag::FootnoteDefinition(_) | Tag::DefinitionList | Tag::DefinitionListTitle | Tag::DefinitionListDefinition => {}
        }
    }

    fn end(&mut self, tag: TagEnd, range: (usize, usize)) {
        match tag {
            TagEnd::Paragraph => {
                if self.quote > 0 || self.table.is_some() {
                    return;
                }
                if let Some(p) = self.para.take()
                    && !p.other
                    && let [(src, alt)] = p.images.as_slice()
                    && let Some(b) = self.blocks.get_mut(p.block)
                {
                    b.out.kind = MdKind::Image;
                    b.out.src.clone_from(src);
                    b.out.alt.clone_from(alt);
                }
                self.sink = Sink::None;
            }
            TagEnd::Heading(_) => {
                if self.quote == 0 {
                    self.sink = Sink::None;
                }
            }
            TagEnd::BlockQuote(_) => {
                self.quote = self.quote.saturating_sub(1);
                if self.quote == 0 {
                    self.sink = Sink::None;
                }
            }
            TagEnd::CodeBlock => {
                self.style.code = false;
                if self.quote > 0 {
                    return;
                }
                if let Sink::Block(i) = self.sink
                    && let Some(b) = self.blocks.get_mut(i)
                {
                    // the code without the line break before its closing fence
                    if let Some(last) = b.out.spans.last_mut()
                        && last.text.ends_with('\n')
                    {
                        last.text.pop();
                        if last.text.ends_with('\r') {
                            last.text.pop();
                        }
                    }
                    if b.fenced {
                        match b.edit {
                            // the code's lines, up to the end of its last one
                            Some((a, z)) => {
                                let z = if self.src.get(..z).is_some_and(|s| s.ends_with('\n')) { z - 1 } else { z };
                                let z = if self.src.get(..z).is_some_and(|s| s.ends_with('\r')) { z - 1 } else { z };
                                b.edit = Some((a, z.max(a)));
                            }
                            // no code yet: the line after the opening fence
                            None => {
                                let after = line_end(self.src, b.range.0);
                                let next = self.src.get(after..).map_or(after, |s| after + s.find('\n').map_or(0, |i| i + 1));
                                let next = next.min(b.range.1);
                                b.edit = Some((next, next));
                            }
                        }
                        b.fixed = true;
                    }
                }
                self.sink = Sink::None;
            }
            TagEnd::HtmlBlock | TagEnd::MetadataBlock(_) => {
                if self.quote == 0 {
                    self.sink = Sink::None;
                }
            }
            TagEnd::List(_) => {
                self.lists.pop();
            }
            TagEnd::Item => {
                if self.quote > 0 {
                    return;
                }
                if let Some(i) = self.items.pop()
                    && let Some(b) = self.blocks.get_mut(i)
                {
                    b.range.1 = b.range.1.max(range.1);
                }
                self.sink = Sink::None;
            }
            TagEnd::Table => {
                self.table = None;
                self.sink = Sink::None;
            }
            TagEnd::TableHead => {
                if let Some(t) = &mut self.table {
                    t.head = false;
                    t.row += 1;
                }
            }
            TagEnd::TableRow => {
                if let Some(t) = &mut self.table {
                    t.row += 1;
                }
            }
            TagEnd::TableCell => {
                if self.quote > 0 {
                    return;
                }
                if let Some(t) = &mut self.table {
                    let cell = MdCell { row: t.row, col: t.col, header: t.head, spans: std::mem::take(&mut t.cell) };
                    t.col += 1;
                    if let Some(b) = self.blocks.get_mut(t.block) {
                        b.out.columns = b.out.columns.max(t.col);
                        b.out.cells.push(cell);
                    }
                }
                self.sink = Sink::None;
            }
            TagEnd::Emphasis => self.style.italic = self.style.italic.saturating_sub(1),
            TagEnd::Strong => self.style.bold = self.style.bold.saturating_sub(1),
            TagEnd::Strikethrough => self.style.strike = self.style.strike.saturating_sub(1),
            TagEnd::Link => {
                self.style.links.pop();
            }
            TagEnd::Image => {
                self.style.links.pop();
                self.style.image = self.style.image.saturating_sub(1);
            }
            TagEnd::Superscript | TagEnd::Subscript => {}
            TagEnd::FootnoteDefinition | TagEnd::DefinitionList | TagEnd::DefinitionListTitle | TagEnd::DefinitionListDefinition => {}
        }
    }
}

/// Add `text` drawn in `style`, joining the last run when it is drawn the same way.
fn add_span(spans: &mut Vec<MdSpan>, text: &str, style: &Style) {
    if text.is_empty() {
        return;
    }
    let span = MdSpan {
        text: String::new(),
        bold: style.bold > 0,
        italic: style.italic > 0,
        code: style.code,
        strike: style.strike > 0,
        link: style.links.last().cloned(),
    };
    if let Some(last) = spans.last_mut()
        && last.bold == span.bold
        && last.italic == span.italic
        && last.code == span.code
        && last.strike == span.strike
        && last.link == span.link
    {
        last.text.push_str(text);
        return;
    }
    spans.push(MdSpan { text: text.to_string(), ..span });
}

/// The list item whose marker is at `at`: what is before the marker, the marker, and where its text begins.
fn mark(src: &str, at: usize) -> Mark {
    let ls = line_start(src, at);
    let lead = src.get(ls..at).unwrap_or_default();
    let lead = if lead.trim().is_empty() { lead.to_string() } else { " ".repeat(width(lead)) };
    let rest = src.get(at..).unwrap_or_default();
    let digits = rest.bytes().take_while(u8::is_ascii_digit).count();
    let marker_len = if digits > 0 { digits + 1 } else { 1 };
    let bullet = rest.get(..marker_len).unwrap_or("-").to_string();
    let after = rest.get(marker_len..).unwrap_or_default();
    let line = after.split('\n').next().unwrap_or_default().trim_end_matches('\r');
    let spaces = line.bytes().take_while(|b| *b == b' ').count();
    // CommonMark: one to four spaces after the marker, else the text starts one space in
    let gap = if line.trim().is_empty() || spaces > 4 { 1 } else { spaces };
    let mut content = at + marker_len + spaces.min(line.len());
    // a task's box and the space after it
    let boxed = line.get(spaces..).unwrap_or_default();
    if boxed.len() >= 3 && boxed.starts_with('[') && boxed.get(2..3) == Some("]") {
        content += 3;
        if boxed.get(3..4) == Some(" ") {
            content += 1;
        }
    }
    Mark { lead: lead.clone(), bullet, content, column: width(&lead) + marker_len + gap, loose: false }
}

/// The editor's text for `range`: lines joined with `\n`, up to `indent` columns taken off all but the first.
fn edit_text(src: &str, (a, b): (usize, usize), indent: usize) -> String {
    let raw = src.get(a..b).unwrap_or_default();
    let mut out = String::with_capacity(raw.len());
    for (n, line) in raw.split('\n').enumerate() {
        let line = line.strip_suffix('\r').unwrap_or(line);
        if n > 0 {
            out.push('\n');
            out.push_str(dedent(line, indent));
        } else {
            out.push_str(line);
        }
    }
    out
}

/// `line` with up to `indent` columns of leading spaces and tabs taken off.
fn dedent(line: &str, indent: usize) -> &str {
    let mut w = 0;
    for (i, c) in line.char_indices() {
        if w >= indent {
            return line.get(i..).unwrap_or_default();
        }
        match c {
            ' ' => w += 1,
            '\t' => w += 4 - w % 4,
            _ => return line.get(i..).unwrap_or_default(),
        }
    }
    ""
}

/// The column a block's continuation lines are indented to.
fn indent_of(src: &str, b: &Block) -> usize {
    if let Some(m) = &b.mark {
        return m.column;
    }
    let Some((a, _)) = b.edit else { return 0 };
    if b.out.kind == MdKind::Heading {
        return 0;
    }
    let ls = line_start(src, a);
    width(src.get(ls..a).unwrap_or_default())
}

/// Read `src` into its blocks, with each block's editor text filled in.
fn read(src: &str) -> Vec<Block> {
    let base = bom(src);
    let body = src.get(base..).unwrap_or_default();
    let mut r = Reader::new(src);
    for (ev, range) in Parser::new_ext(body, options()).into_offset_iter() {
        r.event(ev, (range.start + base, range.end + base));
    }
    let mut blocks = r.blocks;
    for b in &mut blocks {
        if b.edit.is_none() {
            // nothing written yet: an item's text would start after its marker, a heading's after its #
            let at = match (&b.mark, b.out.kind) {
                (Some(m), _) => m.content,
                (None, MdKind::Heading) => {
                    let line = src.get(b.range.0..line_end(src, b.range.0)).unwrap_or_default();
                    let hashes = line.bytes().take_while(|c| *c == b'#').count();
                    b.range.0 + hashes + usize::from(line.as_bytes().get(hashes) == Some(&b' '))
                }
                _ => b.range.0,
            };
            let at = at.min(line_end(src, b.range.0)).max(b.range.0);
            b.edit = Some((at, at));
        }
        let indent = indent_of(src, b);
        if let Some(range) = b.edit {
            b.out.edit = edit_text(src, range, indent);
        }
        b.out.start = u32_of(b.range.0);
        b.out.end = u32_of(b.range.1);
    }
    blocks
}

fn document(source: String, focus: Option<u32>) -> MdDocument {
    let blocks = read(&source).into_iter().map(|b| b.out).collect();
    MdDocument { source, blocks, focus }
}

fn block(blocks: &[Block], index: u32) -> Result<&Block, MobileError> {
    usize::try_from(index).ok().and_then(|i| blocks.get(i)).ok_or_else(|| MobileError::Command(format!("the note has no block {index}")))
}

/// `src` with `range` replaced by `with`.
fn splice(src: &str, (a, b): (usize, usize), with: &str) -> Result<String, MobileError> {
    let (Some(head), Some(tail)) = (src.get(..a), src.get(b..)) else {
        return Err(MobileError::Command("the edit falls inside a character".into()));
    };
    Ok([head, with, tail].concat())
}

/// The editor's `text` written as a block's Markdown: the file's line ending, continuation lines indented.
fn written(src: &str, text: &str, indent: usize) -> String {
    let eol = eol(src);
    let pad = " ".repeat(indent);
    let mut out = String::with_capacity(text.len());
    for (n, line) in text.split('\n').enumerate() {
        let line = line.strip_suffix('\r').unwrap_or(line);
        if n > 0 {
            out.push_str(eol);
            if !line.is_empty() {
                out.push_str(&pad);
            }
        }
        out.push_str(line);
    }
    out
}

/// The whole lines a block covers, and the line ending after them (so removing them leaves no gap).
fn lines_of(src: &str, (a, b): (usize, usize)) -> (usize, usize) {
    let start = line_start(src, a);
    let (_, z) = trimmed(src, (a, b));
    let end = line_end(src, z.max(a));
    let end = if src.get(end..).is_some_and(|s| s.starts_with("\r\n")) {
        end + 2
    } else if src.get(end..).is_some_and(|s| s.starts_with('\n')) {
        end + 1
    } else {
        end
    };
    (start, end)
}

/// Read a Markdown file's text into its blocks.
#[uniffi::export]
pub fn markdown_open(source: String) -> MdDocument {
    document(source, None)
}

/// Write `text` as the Markdown of block `block` (its words, an item's words, a code block's code):
/// only that block's bytes change. A paragraph, quote or table left empty is taken out.
#[uniffi::export]
pub fn markdown_set_text(source: String, block: u32, text: String) -> Result<MdDocument, MobileError> {
    let blocks = read(&source);
    let b = self::block(&blocks, block)?;
    let text = text.replace("\r\n", "\n");
    let text = if b.out.kind == MdKind::Heading { text.split('\n').map(str::trim).collect::<Vec<_>>().join(" ").trim().to_string() } else { text };
    if text == b.out.edit {
        return Ok(document(source, Some(block)));
    }
    if text.trim().is_empty() && !matches!(b.out.kind, MdKind::Item | MdKind::Heading | MdKind::Code) {
        return markdown_remove(source, block);
    }
    let range = b.edit.unwrap_or((b.range.0, b.range.0));
    let mut with = written(&source, &text, indent_of(&source, b));
    // an empty item or heading written right after its marker (`-`, `#`): a space between them
    if range.0 == range.1
        && matches!(b.out.kind, MdKind::Item | MdKind::Heading)
        && source.get(..range.0).and_then(|s| s.chars().last()).is_some_and(|c| !c.is_whitespace())
    {
        with.insert(0, ' ');
    }
    // code into an empty fenced block goes on its own line, before the closing fence
    if range.0 == range.1 && b.fenced && !with.is_empty() {
        with.push_str(eol(&source));
    }
    Ok(document(splice(&source, range, &with)?, Some(block)))
}

/// Tick a task item's box, or untick it: one byte of the file changes.
#[uniffi::export]
pub fn markdown_toggle_task(source: String, block: u32) -> Result<MdDocument, MobileError> {
    let blocks = read(&source);
    let b = self::block(&blocks, block)?;
    let Some(at) = b.task else {
        return Err(MobileError::Command(format!("block {block} is not a task")));
    };
    let ticked = source.get(at + 1..at + 2).is_some_and(|c| c != " ");
    let s = splice(&source, (at + 1, at + 2), if ticked { " " } else { "x" })?;
    Ok(document(s, Some(block)))
}

/// A new item after item `block`, with `text`, written as its neighbours are (marker, box, indent);
/// `focus` is the new item.
#[uniffi::export]
pub fn markdown_add_item(source: String, block: u32, text: String) -> Result<MdDocument, MobileError> {
    let blocks = read(&source);
    let b = self::block(&blocks, block)?;
    let Some(m) = &b.mark else {
        return Err(MobileError::Command(format!("block {block} is not a list item")));
    };
    let eol = eol(&source);
    // after the item and anything nested in it
    let (_, z) = trimmed(&source, b.range);
    let at = line_end(&source, z.max(b.range.0));
    let bullet = match b.out.number {
        Some(n) => {
            let delim = m.bullet.chars().last().unwrap_or('.');
            format!("{}{delim}", n.saturating_add(1))
        }
        None => m.bullet.clone(),
    };
    let task = if b.task.is_some() { "[ ] " } else { "" };
    let gap = if m.loose { eol } else { "" };
    let line = format!("{eol}{gap}{}{bullet} {task}{}", m.lead, written(&source, &text.replace('\n', " "), 0));
    let s = splice(&source, (at, at), &line)?;
    let start = at + eol.len() + gap.len() + m.lead.len();
    let focus = read(&s).iter().position(|x| x.out.kind == MdKind::Item && x.range.0 == start).map(u32_of);
    Ok(document(s, focus))
}

/// A new paragraph of `text` after block `after`, or at the end when `after` is None; `focus` is it.
#[uniffi::export]
pub fn markdown_insert_paragraph(source: String, after: Option<u32>, text: String) -> Result<MdDocument, MobileError> {
    let eol = eol(&source);
    let text = written(&source, text.trim_end_matches(['\n', '\r']), 0);
    if text.trim().is_empty() {
        return Ok(document(source, None));
    }
    let (s, start) = match after {
        Some(i) => {
            let blocks = read(&source);
            let b = self::block(&blocks, i)?;
            let (_, z) = trimmed(&source, b.range);
            let at = line_end(&source, z.max(b.range.0));
            // a line right after would join the new paragraph: keep a blank line before it
            let rest = source.get(at..).unwrap_or_default();
            let rest = rest.strip_prefix(eol).or_else(|| rest.strip_prefix('\n')).unwrap_or(rest);
            let next_blank = rest.is_empty() || rest.starts_with('\n') || rest.starts_with("\r\n");
            let tail = if next_blank { "" } else { eol };
            let piece = format!("{eol}{eol}{text}{tail}");
            (splice(&source, (at, at), &piece)?, at + 2 * eol.len())
        }
        None => {
            let body = source.trim_end_matches(['\n', '\r']);
            let ended = body.len() < source.len();
            let lead = if body.trim().is_empty() { String::new() } else { format!("{eol}{eol}") };
            let end = if ended || body.trim().is_empty() { eol } else { "" };
            let start = body.len() + lead.len();
            (format!("{body}{lead}{text}{end}"), start)
        }
    };
    let focus = read(&s).iter().position(|x| x.range.0 == start).map(u32_of);
    Ok(document(s, focus))
}

/// Take block `block` out: its lines and the line ending after them (an item with what is nested
/// in it). `focus` is the block before it.
#[uniffi::export]
pub fn markdown_remove(source: String, block: u32) -> Result<MdDocument, MobileError> {
    let blocks = read(&source);
    let b = self::block(&blocks, block)?;
    let (a, mut z) = lines_of(&source, b.range);
    // a paragraph's blank line after it goes too, so the blocks around it don't drift apart
    if b.mark.is_none() {
        let rest = source.get(z..).unwrap_or_default();
        if rest.starts_with("\r\n") && a > 0 {
            z += 2;
        } else if rest.starts_with('\n') && a > 0 {
            z += 1;
        }
    }
    let s = splice(&source, (a, z), "")?;
    Ok(document(s, block.checked_sub(1)))
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOTE: &str = "---\ntitle: Groceries\n---\n\n# Shopping\n\nSome **bold** and *italic* text with `code` and a [link](https://example.com).\nA second line.\n\n- [ ] milk\n- [x] eggs\n  - [ ] free range\n- plain item\n\n1. first\n2. second\n\n> a quote\n> on two lines\n\n```rust\nfn main() {}\n```\n\n| Name | Qty |\n|:-----|----:|\n| Milk | 2 |\n| ~~Eggs~~ | 12 |\n\n![a cat](pictures/cat.png)\n\n---\n\nThe end.\n";

    fn kinds(d: &MdDocument) -> Vec<MdKind> {
        d.blocks.iter().map(|b| b.kind).collect()
    }

    fn plain(b: &MdBlock) -> String {
        b.spans.iter().map(|s| s.text.as_str()).collect()
    }

    #[test]
    fn reads_every_kind_of_block() {
        let d = markdown_open(NOTE.into());
        use MdKind::*;
        assert_eq!(kinds(&d), vec![Raw, Heading, Paragraph, Item, Item, Item, Item, Item, Item, Quote, Code, Table, Image, Rule, Paragraph]);
        let b = &d.blocks;
        assert_eq!((b[1].level, plain(&b[1]).as_str()), (1, "Shopping"));
        assert_eq!(plain(&b[2]), "Some bold and italic text with code and a link. A second line.");
        assert!(b[2].spans.iter().any(|s| s.bold && s.text == "bold"));
        assert!(b[2].spans.iter().any(|s| s.italic && s.text == "italic"));
        assert!(b[2].spans.iter().any(|s| s.code && s.text == "code"));
        assert!(b[2].spans.iter().any(|s| s.link.as_deref() == Some("https://example.com") && s.text == "link"));
        assert_eq!((b[3].checked, plain(&b[3]).as_str(), b[3].depth), (Some(false), "milk", 0));
        assert_eq!((b[4].checked, plain(&b[4]).as_str()), (Some(true), "eggs"));
        assert_eq!((b[5].checked, plain(&b[5]).as_str(), b[5].depth), (Some(false), "free range", 1));
        assert_eq!((b[6].checked, b[6].number), (None, None));
        assert_eq!((b[7].number, b[8].number), (Some(1), Some(2)));
        assert_eq!(plain(&b[9]), "a quote on two lines");
        assert_eq!((b[10].lang.as_str(), plain(&b[10]).as_str(), b[10].edit.as_str()), ("rust", "fn main() {}", "fn main() {}"));
        assert_eq!((b[11].columns, b[11].cells.len()), (2, 6));
        assert_eq!(b[11].aligns, vec![MdAlign::Left, MdAlign::Right]);
        assert!(b[11].cells.iter().any(|c| c.row == 2 && c.col == 0 && c.spans.iter().any(|s| s.strike && s.text == "Eggs")));
        assert!(b[11].cells.iter().filter(|c| c.header).count() == 2);
        assert_eq!((b[12].src.as_str(), b[12].alt.as_str()), ("pictures/cat.png", "a cat"));
        assert_eq!(b[3].edit, "milk");
        assert_eq!(b[1].edit, "Shopping");
        assert!(b[2].edit.starts_with("Some **bold** and *italic*"));
    }

    #[test]
    fn opening_changes_nothing() {
        for src in [NOTE, "", "\u{feff}# Hi\r\n\r\n- [ ] a\r\n", "just words"] {
            assert_eq!(markdown_open(src.into()).source, src);
        }
    }

    #[test]
    fn ticking_a_task_changes_one_byte() {
        let d = markdown_open(NOTE.into());
        let t = markdown_toggle_task(NOTE.into(), 3).unwrap();
        assert_eq!(t.blocks[3].checked, Some(true));
        assert_eq!(t.source, NOTE.replacen("- [ ] milk", "- [x] milk", 1));
        let back = markdown_toggle_task(t.source, 3).unwrap();
        assert_eq!(back.source, NOTE);
        assert_eq!(back.blocks, d.blocks);
        let nested = markdown_toggle_task(NOTE.into(), 5).unwrap();
        assert_eq!(nested.source, NOTE.replacen("  - [ ] free range", "  - [x] free range", 1));
        assert!(markdown_toggle_task(NOTE.into(), 6).is_err());
        // an X ticks too, and unticks to a space
        let up = markdown_toggle_task("- [X] done\n".into(), 0).unwrap();
        assert_eq!(up.source, "- [ ] done\n");
    }

    #[test]
    fn editing_a_block_leaves_the_rest_byte_for_byte() {
        let d = markdown_open(NOTE.into());
        let e = markdown_set_text(NOTE.into(), 2, "Now *only* this.".into()).unwrap();
        let old = &d.blocks[2];
        let expect = format!("{}Now *only* this.{}", &NOTE[..old.start as usize], &NOTE[old.end as usize..]);
        assert_eq!(e.source, expect);
        // an item's words, its marker and box kept
        let e = markdown_set_text(NOTE.into(), 3, "oat milk".into()).unwrap();
        assert_eq!(e.source, NOTE.replacen("- [ ] milk", "- [ ] oat milk", 1));
        // a heading
        let e = markdown_set_text(NOTE.into(), 1, "Shopping list".into()).unwrap();
        assert_eq!(e.source, NOTE.replacen("# Shopping\n", "# Shopping list\n", 1));
        // code between its fences
        let e = markdown_set_text(NOTE.into(), 10, "fn main() {\n    println!(\"hi\");\n}".into()).unwrap();
        assert_eq!(e.source, NOTE.replacen("fn main() {}\n", "fn main() {\n    println!(\"hi\");\n}\n", 1));
        // unchanged text: unchanged file
        assert_eq!(markdown_set_text(NOTE.into(), 2, d.blocks[2].edit.clone()).unwrap().source, NOTE);
        for (i, b) in d.blocks.iter().enumerate() {
            assert_eq!(markdown_set_text(NOTE.into(), i as u32, b.edit.clone()).unwrap().source, NOTE, "block {i}");
        }
    }

    #[test]
    fn writing_markdown_into_a_block_makes_it_that_block() {
        let e = markdown_set_text(NOTE.into(), 2, "## Notes".into()).unwrap();
        assert_eq!(e.blocks[2].kind, MdKind::Heading);
        assert_eq!(e.blocks[2].level, 2);
    }

    #[test]
    fn nested_and_crlf_edits_keep_their_indent_and_line_endings() {
        let src = "- one\r\n  - two\r\n- three\r\n";
        let d = markdown_open(src.into());
        assert_eq!(d.blocks.iter().map(plain).collect::<Vec<_>>(), vec!["one", "two", "three"]);
        let e = markdown_set_text(src.into(), 1, "two\nand more".into()).unwrap();
        assert_eq!(e.source, "- one\r\n  - two\r\n    and more\r\n- three\r\n");
        assert_eq!(e.blocks[1].edit, "two\nand more");
        assert_eq!(markdown_set_text(e.source.clone(), 1, "two\nand more".into()).unwrap().source, e.source);
        let p = "intro\r\n\r\nline one\r\nline two\r\n";
        let e = markdown_set_text(p.into(), 1, "line one\nline 2".into()).unwrap();
        assert_eq!(e.source, "intro\r\n\r\nline one\r\nline 2\r\n");
    }

    #[test]
    fn adds_items_written_like_their_neighbours() {
        let e = markdown_add_item(NOTE.into(), 3, "bread".into()).unwrap();
        assert_eq!(e.source, NOTE.replacen("- [ ] milk\n", "- [ ] milk\n- [ ] bread\n", 1));
        assert_eq!(e.focus, Some(4));
        assert_eq!(plain(&e.blocks[4]), "bread");
        // after an item with a nested one: after the nested one
        let e = markdown_add_item(NOTE.into(), 4, "".into()).unwrap();
        assert_eq!(e.source, NOTE.replacen("  - [ ] free range\n", "  - [ ] free range\n- [ ] \n", 1));
        assert_eq!(e.blocks[e.focus.unwrap() as usize].checked, Some(false));
        // nested, numbered
        let e = markdown_add_item(NOTE.into(), 5, "cage free".into()).unwrap();
        assert!(e.source.contains("  - [ ] free range\n  - [ ] cage free\n"));
        let e = markdown_add_item(NOTE.into(), 8, "third".into()).unwrap();
        assert!(e.source.contains("2. second\n3. third\n"));
        assert_eq!(e.blocks[e.focus.unwrap() as usize].number, Some(3));
        // the last line of a file with no line ending
        let e = markdown_add_item("* a".into(), 0, "b".into()).unwrap();
        assert_eq!(e.source, "* a\n* b");
        // an empty new item can be written into
        let e = markdown_add_item("- [ ] a\n".into(), 0, "".into()).unwrap();
        let e = markdown_set_text(e.source, 1, "b".into()).unwrap();
        assert_eq!(e.source, "- [ ] a\n- [ ] b\n");
        // a loose list stays loose
        let e = markdown_add_item("- a\n\n- b\n".into(), 1, "c".into()).unwrap();
        assert_eq!(e.source, "- a\n\n- b\n\n- c\n");
    }

    #[test]
    fn removes_and_inserts_blocks() {
        let e = markdown_remove(NOTE.into(), 6).unwrap();
        assert_eq!(e.source, NOTE.replacen("- plain item\n", "", 1));
        let e = markdown_remove("a\n\nb\n\nc\n".into(), 1).unwrap();
        assert_eq!(e.source, "a\n\nc\n");
        // a paragraph emptied is taken out
        let e = markdown_set_text("a\n\nb\n\nc\n".into(), 1, "  ".into()).unwrap();
        assert_eq!(e.source, "a\n\nc\n");
        let e = markdown_insert_paragraph("a\n\nc\n".into(), Some(0), "b".into()).unwrap();
        assert_eq!(e.source, "a\n\nb\n\nc\n");
        assert_eq!(e.focus, Some(1));
        let e = markdown_insert_paragraph("# T\nc\n".into(), Some(0), "b".into()).unwrap();
        assert_eq!(e.source, "# T\n\nb\n\nc\n");
        assert_eq!(e.focus, Some(1));
        let e = markdown_insert_paragraph("a\n".into(), None, "b".into()).unwrap();
        assert_eq!((e.source.as_str(), e.focus), ("a\n\nb\n", Some(1)));
        let e = markdown_insert_paragraph("a".into(), None, "b".into()).unwrap();
        assert_eq!(e.source, "a\n\nb");
        let e = markdown_insert_paragraph(String::new(), None, "first".into()).unwrap();
        assert_eq!((e.source.as_str(), e.focus), ("first\n", Some(0)));
        assert!(markdown_remove(NOTE.into(), 99).is_err());
    }

    #[test]
    fn empty_items_and_headings_can_be_written_into() {
        let e = markdown_set_text("- [ ] \n".into(), 0, "now".into()).unwrap();
        assert_eq!(e.source, "- [ ] now\n");
        let e = markdown_set_text("-\n".into(), 0, "now".into()).unwrap();
        assert_eq!(e.source, "- now\n");
        let e = markdown_set_text("#\n\ntext\n".into(), 0, "Title".into()).unwrap();
        assert_eq!(e.source, "# Title\n\ntext\n");
        // a new task at the end, then its words
        let e = markdown_insert_paragraph("# List\n".into(), None, "- [ ] ".into()).unwrap();
        let t = e.focus.unwrap();
        assert_eq!((e.blocks[t as usize].kind, e.blocks[t as usize].checked), (MdKind::Item, Some(false)));
        let e = markdown_set_text(e.source, t, "call mum".into()).unwrap();
        assert_eq!(e.source, "# List\n\n- [ ] call mum\n");
        let e = markdown_set_text("```\n```\n".into(), 0, "code".into()).unwrap();
        assert_eq!(e.source, "```\ncode\n```\n");
    }

    #[test]
    fn loose_items_and_their_later_paragraphs() {
        let src = "- first\n\n  more about it\n\n- second\n";
        let d = markdown_open(src.into());
        assert_eq!(kinds(&d), vec![MdKind::Item, MdKind::Paragraph, MdKind::Item]);
        assert_eq!(d.blocks[1].depth, 1);
        let e = markdown_set_text(src.into(), 1, "more\nlines".into()).unwrap();
        assert_eq!(e.source, "- first\n\n  more\n  lines\n\n- second\n");
    }

    #[test]
    fn pictures_in_text_and_on_their_own() {
        let d = markdown_open("![one](a.png)\n\nsee ![two](b.png) here\n".into());
        assert_eq!(kinds(&d), vec![MdKind::Image, MdKind::Paragraph]);
        assert_eq!(plain(&d.blocks[1]), "see two here");
        assert!(d.blocks[1].spans.iter().any(|s| s.italic && s.link.as_deref() == Some("b.png")));
    }

    #[test]
    fn no_edit_panics_on_any_block_of_odd_input() {
        let odd = "<div>\nhtml\n</div>\n\n> - [ ] quoted task\n> ```\n> code\n> ```\n\n    indented code\n\nSetext\n======\n\n* \n\n| a |\n|---|\n\nwide 日本語 text ✓\n\n[^1]: footnote\n";
        let d = markdown_open(odd.into());
        assert_eq!(d.source, odd);
        for (i, b) in d.blocks.iter().enumerate() {
            let i = i as u32;
            assert_eq!(markdown_set_text(odd.into(), i, b.edit.clone()).unwrap().source, odd, "block {i}");
            markdown_set_text(odd.into(), i, "changed ✓ text".into()).unwrap();
            markdown_insert_paragraph(odd.into(), Some(i), "new".into()).unwrap();
            markdown_remove(odd.into(), i).unwrap();
            if b.kind == MdKind::Item {
                markdown_add_item(odd.into(), i, "x".into()).unwrap();
            }
        }
        let setext = d.blocks.iter().position(|b| b.kind == MdKind::Heading).unwrap() as u32;
        let e = markdown_set_text(odd.into(), setext, "Renamed".into()).unwrap();
        assert!(e.source.contains("Renamed\n======\n"));
    }
}
