package org.jackboxcheck.availability.play;

import org.json.JSONObject;
import org.jackboxcheck.availability.core.*;

/**
 * Conservative runtime adapter for an unambiguous semantic HTML sign-in form.
 * No copied controller code, native bridge, credential reading, or retrying clicks.
 */
public final class JoinForm {
    private JoinForm(){}
    public static String script(Endpoint controller,String rawCode,String rawNick,boolean submit){
        String code=RoomInput.code(rawCode);
        String nick=rawNick==null?"":rawNick.trim();
        if(!ControllerPolicy.playable(controller)||code==null||nick.isEmpty()||nick.length()>32)return null;
        return "(function(){"+
            "const origin="+JSONObject.quote("https://"+controller.host)+", code="+JSONObject.quote(code)+", nick="+JSONObject.quote(nick)+", submit="+submit+";"+
            "if(location.origin!==origin||location.pathname!=='/'||window.top!==window)return 'unsupported';"+
            "const visible=e=>!!(e.offsetWidth||e.offsetHeight||e.getClientRects().length)&&!e.disabled&&!e.readOnly;"+
            "const key=e=>(e.id+' '+e.name).toLowerCase().split(/[^a-z]+/).filter(Boolean);"+
            "const has=(e,keys)=>key(e).some(k=>keys.includes(k));"+
            "const fields=[...document.querySelectorAll('input')].filter(e=>visible(e)&&['text','search',''].includes(e.getAttribute('type')||'text'));"+
            "const rooms=fields.filter(e=>has(e,['roomcode','room','code'])&&(e.maxLength===4||e.name.toLowerCase()==='roomcode'||e.id.toLowerCase()==='roomcode'));"+
            "const names=fields.filter(e=>has(e,['playername','nickname','name','nick']));"+
            "if(rooms.length!==1||names.length!==1||rooms[0]===names[0])return 'unsupported';"+
            "const r=rooms[0],n=names[0];"+
            "const form=r.form;if(!form||n.form!==form||form.querySelector('input[type=password]'))return 'unsupported';"+
            "if(new URL(form.getAttribute('action')||location.href,location.href).origin!==origin)return 'unsupported';"+
            "const buttons=[...form.querySelectorAll('button,input[type=submit]')].filter(e=>"+
            "(e.offsetWidth||e.offsetHeight||e.getClientRects().length)&&['play','join','играть','войти','подключиться'].includes((e.textContent||e.value||'').trim().toLowerCase()));"+
            "if(buttons.length!==1)return 'unsupported';"+
            "const set=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;"+
            "for(const [e,v] of [[r,code],[n,nick]]){set.call(e,v);e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));}"+
            "if(r.value.toUpperCase()!==code||n.value!==nick)return 'unsupported';"+
            "if(submit&&!buttons[0].disabled&&buttons[0].isConnected){buttons[0].click();return 'submitted';}"+
            "return 'filled';})()";
    }
}
