package io.cloudsoft.winrm4j.service.shell;

import java.util.ArrayList;
import java.util.List;

import javax.xml.bind.annotation.XmlAccessType;
import javax.xml.bind.annotation.XmlAccessorType;
import javax.xml.bind.annotation.XmlElement;
import javax.xml.bind.annotation.XmlType;

/**
 * WS-Man Windows Shell input sent to an already-running command.
 */
@XmlAccessorType(XmlAccessType.FIELD)
@XmlType(name = "Send", propOrder = {
        "stream"
})
public class Send {

    @XmlElement(name = "Stream", required = true)
    protected List<StreamType> stream;

    /**
     * Returns the live list of input streams in this Send request.
     */
    public List<StreamType> getStream() {
        if (stream == null) {
            stream = new ArrayList<>();
        }
        return stream;
    }
}
