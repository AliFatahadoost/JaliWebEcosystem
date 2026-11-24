package jaliwebengine.JaliUtils;

public class wordParser {
    
    private String text;
    private String selectedWord = "";
    private String textBeforeCursor = "";
    private String textAfterCursor;
    
    public wordParser(String text)
    {
        this.text = text.replace(",", " , ")
                        .replace("(", " ( ")
                        .replace(")", " ) ")
                        .replace("[", " [ ")
                        .replace("]", " ] ")
                        .replace("{", " { ")
                        .replace("}", " } ")
                        .replace(";", " ; ")
                        .replace("=", " = ")
                        .replace("`", " ` ")
                        .strip().replaceAll("\\s+", " ");
        this.textAfterCursor = this.text;
    }
    
    public String getCurrentWord(){return this.selectedWord;}
    public String goToNextWord()
    {
        this.textAfterCursor = textAfterCursor.strip();
        this.textBeforeCursor = textBeforeCursor.strip();
        String temp;
        if(textAfterCursor.indexOf(" ") != -1){
            temp = textAfterCursor.substring(0, textAfterCursor.indexOf(" "));
            //textBeforeCursor = textAfterCursor.substring(0, textAfterCursor.indexOf(" ")) +" "+ textBeforeCursor;
            textAfterCursor = textAfterCursor.substring(textAfterCursor.indexOf(" ")).strip();
        }
        else
        {
            temp = textAfterCursor.substring(0);
            //textBeforeCursor = textAfterCursor.substring(0) +" "+ textBeforeCursor;
            textAfterCursor = "";
        }
        if(temp.contains("`"))
        {
            if(textAfterCursor.indexOf("`") != -1){
                temp = temp + textAfterCursor.substring(0, textAfterCursor.indexOf("`") + 1);
                //textBeforeCursor = textAfterCursor.substring(0, textAfterCursor.indexOf("`") + 1) +" "+ textBeforeCursor;
                textAfterCursor = textAfterCursor.substring(textAfterCursor.indexOf("`") + 1);
            }
            else
                System.out.println("the string which you started with ` doesn't end with an ` which causes problems in the parser");
        }   
        this.selectedWord = temp.replace(" `", "`").replace("` ", "`").replace(" ` ", "`");
        textBeforeCursor = temp + " " + textBeforeCursor + " ";
        return this.selectedWord;
    }
    
    public String goToPastWord()
    {
        this.textAfterCursor = textAfterCursor.strip();
        this.textBeforeCursor = textBeforeCursor.strip();
        
        String temp;
        if(textBeforeCursor.indexOf(" ") != -1){
            temp = textBeforeCursor.substring(0, textBeforeCursor.indexOf(" "));
            //textAfterCursor = textBeforeCursor.substring(0, textBeforeCursor.indexOf(" ")) +" "+ textAfterCursor;
            textBeforeCursor = textBeforeCursor.substring(textBeforeCursor.indexOf(" ")).strip();
        }
        else
        {
            temp = textBeforeCursor.substring(0);
            //textAfterCursor = textBeforeCursor.substring(0) +" "+ textAfterCursor;
            textBeforeCursor = "";
        }
        if(temp.contains("`"))
        {
            if(textBeforeCursor.indexOf("`") != -1){
                temp = temp + textBeforeCursor.substring(0, textBeforeCursor.indexOf("`") + 1);
                //textAfterCursor = textBeforeCursor.substring(0, textBeforeCursor.indexOf("`") + 1) +" "+ textAfterCursor;
                textBeforeCursor = textBeforeCursor.substring(textBeforeCursor.indexOf("`") + 1);
            }
            else
                System.out.println("the string which you started with ` doesn't end with an ` which causes problems in the parser");
        }   
        this.selectedWord = temp.replace(" `", "`").replace("` ", "`").replace(" ` ", "`");
        textAfterCursor = temp + " " + textAfterCursor + " ";
        return this.selectedWord;
    }
}
