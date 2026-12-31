package org.jackboxcheck.availability.play;

import org.json.JSONObject;
import org.jackboxcheck.availability.core.*;

/**
 * One bounded DOM attempt against a trusted controller home.
 * Supports semantic SPA sign-in controls without a form element.
 * No controller source, native bridge, credential reading or room probing.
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
            "if(submit&&window.__jackboxClientSubmitted)return 'submitted';"+
            "const visible=e=>e.isConnected&&!!(e.offsetWidth||e.offsetHeight||e.getClientRects().length)&&getComputedStyle(e).visibility==='visible'&&getComputedStyle(e).display!=='none'&&!e.closest('[hidden],[aria-hidden=true]');"+
            "const normal=s=>String(s||'').toLowerCase().replace(/[^a-zа-яё0-9]+/g,' ').trim();"+
            "const compact=s=>normal(s).replace(/ /g,'');"+
            "const hints=e=>[e.id,e.name,e.placeholder,e.getAttribute('aria-label'),e.getAttribute('autocomplete'),...Array.from(e.labels||[],l=>l.textContent)].map(compact);"+
            "const roomKeys=['roomcode','room','code','roomid','код','кодкомнаты','кодигры','enterroomcode','введитекод','введитекодкомнаты'];"+
            "const nameKeys=['playername','username','nickname','name','nick','player','имя','имяигрока','ник','никнейм','вашеимя','yourname','entername','введитеимя','введитеник'];"+
            "const fields=[...document.querySelectorAll('input')].filter(e=>visible(e)&&!e.disabled&&!e.readOnly&&['text','search','tel'].includes(e.type));"+
            "const rooms=fields.filter(e=>hints(e).some(k=>roomKeys.includes(k))&&(e.maxLength<0||e.maxLength===4||e.maxLength>=4&&hints(e).includes('roomcode')));"+
            "const names=fields.filter(e=>hints(e).some(k=>nameKeys.includes(k)));"+
            "if(rooms.length!==1||names.length!==1||rooms[0]===names[0])return 'waiting';"+
            "const r=rooms[0],n=names[0];"+
            "if(r.form!==n.form)return 'unsupported';"+
            "const form=r.form;if(form&&new URL(form.getAttribute('action')||location.href,location.href).origin!==origin)return 'unsupported';"+
            "const joinKeys=['play','join','join game','connect','играть','войти','подключиться','присоединиться','войти в игру','начать игру'];"+
            "let root=form||r.parentElement,button=null;"+
            "while(root){"+
            "if(root.contains(n)){"+
            "if(root.querySelector('input[type=password]')||fields.filter(e=>root.contains(e)).length!==2)return 'unsupported';"+
            "const buttons=[...root.querySelectorAll('button,input[type=submit],[role=button]')].filter(e=>visible(e)&&joinKeys.includes(normal(e.getAttribute('aria-label')||e.value||e.textContent)));"+
            "if(buttons.length>1)return 'unsupported';if(buttons.length===1){button=buttons[0];break;}"+
            "}if(form||root===document.body)break;root=root.parentElement;}"+
            "if(!button)return 'waiting';"+
            "if(button.form&&new URL(button.getAttribute('formaction')||button.form.getAttribute('action')||location.href,location.href).origin!==origin)return 'unsupported';"+
            "const set=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;"+
            "let changed=false;for(const [e,v] of [[r,code],[n,nick]]){if(e.value!==v){changed=true;set.call(e,v);e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));}}"+
            "if(!r.isConnected||!n.isConnected||r.value.toUpperCase()!==code||n.value!==nick)return 'waiting';"+
            "if(!submit)return 'filled';"+
            "if(changed||!visible(button)||button.disabled||button.getAttribute('aria-disabled')==='true')return 'waiting';"+
            "window.__jackboxClientSubmitted=true;button.click();return 'submitted';})()";
    }
}
