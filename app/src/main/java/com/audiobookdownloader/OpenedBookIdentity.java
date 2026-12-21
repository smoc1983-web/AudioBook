package com.audiobookdownloader;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Strict work identity for an opened audio page; ignores only known presentation wrappers. */
public final class OpenedBookIdentity {
    private static final Pattern PREFIX=Pattern.compile("(?iu)^\\s*аудиокнига\\s*[:—–-]?\\s+");
    private static final Pattern SEO=Pattern.compile("(?iu)\\s+(?:заблудись\\s+бесплатно|аудиокнига\\s+бесплатно|слушать\\s+онлайн\\s+бесплатно|слушать\\s+бесплатно)[! .…]*$");
    private static final Pattern BOOKINFO_TITLE=Pattern.compile("(?iu)\\s+[-—–|]\\s*(.+?)\\s*,\\s*слушать\\s+аудиокнигу[.!…\\s]*$");
    private static final Pattern AUTHOR=Pattern.compile("(?iu)\\s+[-—–|]\\s*автор\\s*:?\\s+(.+?)\\s*$");
    private static final Pattern VOLUME=Pattern.compile("^\\s*(\\d+(?:[.,]\\d+)?)\\s*[.\\-–—:]\\s*(.+)$");
    private OpenedBookIdentity(){}
    private static String trim(String s){return s.trim().replaceAll("^[\\s«»\"“”]+|[\\s«»\"“”]+$","").trim();}
    /** Legacy site wrapper explicitly carries an author; do not infer authors from arbitrary titles. */
    public static String presentationAuthor(String raw){
        String s=trim(raw==null?"":raw);
        Matcher suffix=AUTHOR.matcher(s);
        if(suffix.find()&&SEO.matcher(s.substring(0,suffix.start())).find())return trim(suffix.group(1));
        return "";
    }
    public static String cleanPresentation(String raw,String author){
        String s=trim(raw==null?"":raw);
        // Bookinfo SEO title: <work> — <author>, слушать аудиокнигу.
        // Strip the author only when the parsed/expected author independently agrees.
        Matcher seo=BOOKINFO_TITLE.matcher(s);
        if(seo.find()&&!SeriesAuthorityRules.author(author).isEmpty()
                &&SeriesAuthorityRules.author(author).equals(SeriesAuthorityRules.author(seo.group(1))))
            s=s.substring(0,seo.start());
        Matcher m=AUTHOR.matcher(s);
        if(m.find()&&!SeriesAuthorityRules.author(author).isEmpty()
                &&SeriesAuthorityRules.author(author).equals(SeriesAuthorityRules.author(m.group(1))))
            s=s.substring(0,m.start());
        s=PREFIX.matcher(s).replaceFirst("");
        s=SEO.matcher(s).replaceFirst("");
        s=s.replaceFirst("(?iu)\\s*\\(\\s*\\+?\\s*бонус\\s*\\)\\s*$","");
        // A named bonus story appended to an explicitly numbered volume is not another volume.
        s=s.replaceFirst("(?iu)((?<![\\p{L}\\p{N}_])том\\s+(?:\\d+|[ivxlcdm]+|первый|второй))\\s*;\\s*\\+\\s*рассказ\\s+[^;]+$","$1");
        return trim(s);
    }
    public static String titleKey(String value){
        // Explicit volume words only; the work name and the volume number remain significant.
        String s=value.replaceAll("(?iu)(?<![\\p{L}\\p{N}_])(том|часть|книга)\\s+перв(?:ый|ая|ое)(?=\\s|[.!,]|$)","$1 1")
            .replaceAll("(?iu)(?<![\\p{L}\\p{N}_])(том|часть|книга)\\s+втор(?:ой|ая|ое)(?=\\s|[.!,]|$)","$1 2");
        return SeriesAuthorityRules.title(s);
    }
    private static final class Part {
        final String key; final Double number;
        Part(String key,Double number){this.key=key;this.number=number;}
    }
    public static String cycleTitlePrefix(String cycle){
        return trim(cycle==null?"":cycle).replaceFirst("[\\s.?!…]+$","");
    }
    private static Part part(String raw,String author,String cycle){
        String s=cleanPresentation(raw,author);
        String c=cycleTitlePrefix(cycle);
        if(!c.isEmpty()&&s.length()>c.length()&&s.regionMatches(true,0,c,0,c.length())
                &&!Character.isLetterOrDigit(s.charAt(c.length()))){
            String rest=s.substring(c.length()).trim().replaceFirst("^[\\s.?!…\\-–—:]+","");
            Matcher m=VOLUME.matcher(rest);
            if(m.matches()){
                Double n=null;
                try{n=Double.valueOf(m.group(1).replace(',','.'));}catch(NumberFormatException ignored){}
                return new Part(titleKey(m.group(2)),n);
            }
            if(!rest.isEmpty())return new Part(titleKey(rest),null);
        }
        // A descriptive subtitle of the official series heading is not printed on every work.
        // Only the explicit heading prefix before ". " is eligible; never strip an arbitrary first word.
        int separator=c.indexOf(". ");
        if(separator>0)return part(s,author,c.substring(0,separator));
        return new Part(titleKey(s),null);
    }
    /** Some audio sites explicitly number a first work published under the bare cycle title. */
    public static String firstBookAlias(String officialTitle,String cycle,Double order) {
        if(order==null||order!=1.0)return "";
        String series=SeriesAuthorityRules.series(cycle);
        return !series.isEmpty()&&titleKey(officialTitle).equals(series)?series+" книга 1":"";
    }
    public static boolean matches(String wanted,String actual,String wantedAuthor,String actualAuthor,String cycle,Double expectedOrder){
        String embeddedWanted=presentationAuthor(wanted),embeddedActual=presentationAuthor(actual);
        String wa=SeriesAuthorityRules.author(wantedAuthor),aa=SeriesAuthorityRules.author(actualAuthor);
        String ew=SeriesAuthorityRules.author(embeddedWanted),ea=SeriesAuthorityRules.author(embeddedActual);
        if(!wa.isEmpty()&&!ew.isEmpty()&&!wa.equals(ew))return false;
        if(!aa.isEmpty()&&!ea.isEmpty()&&!aa.equals(ea))return false;
        if(wa.isEmpty())wa=ew;
        if(aa.isEmpty())aa=ea;
        if(!wa.isEmpty()&&!aa.isEmpty()&&!wa.equals(aa))return false;
        String author=!wa.isEmpty()?(SeriesAuthorityRules.author(wantedAuthor).isEmpty()?embeddedWanted:wantedAuthor)
            :(SeriesAuthorityRules.author(actualAuthor).isEmpty()?embeddedActual:actualAuthor);
        String firstBook=firstBookAlias(cleanPresentation(wanted,author),cycle,expectedOrder);
        if(!wa.isEmpty()&&wa.equals(aa)&&!firstBook.isEmpty()
                &&firstBook.equals(titleKey(cleanPresentation(actual,author))))return true;
        Part a=part(wanted,author,cycle),b=part(actual,author,cycle);
        if(a.key.isEmpty()||!a.key.equals(b.key))return false;
        if(a.number!=null&&b.number!=null&&!a.number.equals(b.number))return false;
        // The official catalogue position is not the printed number in a series title.
        // E.g. Fayroll-12 can occupy position 14 when earlier works have multiple volumes.
        // Compare explicit title numbers to each other, not to the catalogue ordinal.
        return true;
    }
}
